package com.xjtu.toolbox.notification

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.util.Log
import androidx.work.CoroutineWorker
import androidx.work.Data
import androidx.work.ExistingWorkPolicy
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import com.xjtu.toolbox.auth.LoginType
import com.xjtu.toolbox.account.AccountContext
import com.xjtu.toolbox.account.AccountStore
import com.xjtu.toolbox.auth.StaleSessionOperation
import com.xjtu.toolbox.auth.withSessionGuard
import com.xjtu.toolbox.dev.DemoOptions
import com.xjtu.toolbox.home.HomeStatsRefresher
import com.xjtu.toolbox.library.AppLibrarySession
import com.xjtu.toolbox.library.LibraryApi
import com.xjtu.toolbox.library.LibraryStatus
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

private const val TAG = "LibraryAction"

/** 通知上的「签到」按钮（#204）：后台现查预约拿最新链接再签，不打开 App。 */
class LibraryActionReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != INTENT_ACTION) return
        val action = intent.getStringExtra(LibraryReminderWorker.KEY_ACTION) ?: return
        if (intent.getBooleanExtra(KEY_DEMO, false)) {
            com.xjtu.toolbox.dev.DemoNotificationScript.signIn(context, action, intent.getStringExtra(KEY_MODE), goAsync())
            return
        }
        val account = intent.getStringExtra(KEY_ACCOUNT) ?: return
        val mode = intent.getStringExtra(KEY_MODE) ?: return
        val generation = DemoOptions.generation
        DemoOptions.publishIfCurrent(generation) {
            if (!isActionCurrent(mode, account)) return@publishIfCurrent
            if (!HomeStatsRefresher.isOnline(context)) {
                ReminderNotifier.notifyLibrary(context, account, action, null, status = "无网络，稍后重试")
                return@publishIfCurrent
            }
            ReminderNotifier.notifyLibrary(context, account, action, null, status = "正在签到…", withAction = false)
            fun restore() = DemoOptions.publishIfCurrent(generation) {
                if (isActionCurrent(mode, account)) ReminderNotifier.notifyLibrary(context, account, action, null, status = NOT_SENT)
            }
            runCatching { WorkManager.getInstance(context.applicationContext).enqueueUniqueWork(
                UNIQUE_WORK,
                ExistingWorkPolicy.REPLACE,
                OneTimeWorkRequestBuilder<LibraryActionWorker>()
                    .setInputData(Data.Builder()
                        .putString(LibraryReminderWorker.KEY_ACTION, action)
                        .putString(KEY_ACCOUNT, account)
                        .putString(KEY_MODE, mode)
                        .build())
                    .build(),
            ).result }.onSuccess { result ->
                // 入队失败也可能异步报告，同样换回签到按钮
                result.addListener({
                    runCatching { result.get() }.onFailure { Log.w(TAG, "签到任务入队失败", it); restore() }
                }, Runnable::run)
            }.onFailure {
                Log.w(TAG, "排不上签到任务", it)
                restore()
            }
        }
    }

    companion object {
        const val INTENT_ACTION = "com.xjtu.toolbox.action.LIBRARY_SIGN"
        internal const val KEY_ACCOUNT = "library_action_account"
        internal const val KEY_MODE = "library_action_mode"
        internal const val KEY_DEMO = "library_action_demo"
        private const val UNIQUE_WORK = "library_notification_action"
    }
}

class LibraryActionWorker(
    context: Context,
    params: WorkerParameters,
) : CoroutineWorker(context, params) {

    private sealed interface Outcome {
        data object Done : Outcome
        data class Failed(val text: String) : Outcome
    }

    override suspend fun doWork(): Result {
        val app = applicationContext
        val action = inputData.getString(LibraryReminderWorker.KEY_ACTION) ?: return Result.success()
        val account = inputData.getString(LibraryActionReceiver.KEY_ACCOUNT) ?: return Result.success()
        val mode = inputData.getString(LibraryActionReceiver.KEY_MODE) ?: return Result.success()
        val generation = DemoOptions.generation
        val epoch = AccountContext.switchEpoch
        // 没发出去就把进度卡换回可点的签到按钮；会话已换（含切走再切回）则不动，旧结果不写进当前会话的通知。
        fun restoreButton(text: String) = DemoOptions.publishIfCurrent(generation) {
            if (AccountContext.switchEpoch == epoch && isActionCurrent(mode, account)) {
                ReminderNotifier.notifyLibrary(app, account, action, null, status = text)
            }
        }
        if (!isActionCurrent(mode, account)) return Result.success()
        HeadlessSessions.manager() ?: return Result.success().also { restoreButton(NOT_SENT) }
        val current = DemoOptions.captureNormalSession()
        fun ownsAction() = current() && AccountContext.activeAccountId == account && isActionCurrent(mode, account)
        // OkHttp 的阻塞读不响应协程取消（客户端无 callTimeout，重登还会多发请求），放到进程级作用域里跑：
        // 超时直接返回，残留请求受读超时兜底，结果仍会经 LibraryStatus 发布；
        // 加锁串行，REPLACE 起的新任务等旧请求结束后再现查按钮，避免重复签到。
        val job = signScope.async {
            signLock.withLock {
                withSessionGuard(::ownsAction) { signIn(action, account, generation, ::ownsAction) }
            }
        }
        val outcome = try {
            withTimeoutOrNull(TIMEOUT_MS) { job.await() }
                ?: Outcome.Failed("签到超时，可能已生效，请打开 App 确认")
        } catch (_: StaleSessionOperation) {
            restoreButton(NOT_SENT)
            return Result.success()
        } catch (e: CancellationException) {
            // Worker 被系统取消时一并取消（尚在排队的不再发请求）
            job.cancel()
            throw e
        }
        DemoOptions.publishIfCurrent(generation) {
            if (!ownsAction()) return@publishIfCurrent
            when (outcome) {
                Outcome.Done -> ReminderNotifier.cancelLibrary(app)
                is Outcome.Failed -> ReminderNotifier.notifyLibrary(app, account, action, null, status = outcome.text)
            }
        }
        return Result.success()
    }

    private suspend fun signIn(action: String, account: String, generation: Long, current: () -> Boolean): Outcome = try {
        fun publish(booking: com.xjtu.toolbox.library.MyBookingInfo?) = DemoOptions.publishIfCurrent(generation) {
            if (current()) LibraryStatus.publish(applicationContext, booking, account)
        }
        val site = HeadlessSessions.site(LoginType.LIBRARY)
        if (site == null) Outcome.Failed("登录需要验证，请打开 App 签到")
        else withContext(Dispatchers.IO) {
            val api = LibraryApi(AppLibrarySession(site))
            val booking = api.fetchMyBooking().getOrThrow()
            val url = booking?.actionUrls?.get(action)
            if (url == null) {
                publish(booking)
                return@withContext Outcome.Done
            }
            com.xjtu.toolbox.auth.checkSessionGuard()
            val result = api.executeAction(url)
            val after = api.fetchMyBooking().onSuccess(::publish)
            if (result.success && after.getOrNull()?.actionUrls?.containsKey(action) != true) Outcome.Done
            else Outcome.Failed(result.message.ifBlank { "签到未生效" })
        }
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        Log.w(TAG, "通知签到失败", e)
        Outcome.Failed("签到失败，请稍后重试")
    }

    private companion object {
        const val TIMEOUT_MS = 30_000L
        val signScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        val signLock = Mutex()
    }
}

private const val NOT_SENT = "签到没有发出，请重试"

private fun isActionCurrent(mode: String, account: String): Boolean =
    !DemoOptions.isActive() && DemoOptions.modeToken == mode && AccountStore().activeAccountId() == account
