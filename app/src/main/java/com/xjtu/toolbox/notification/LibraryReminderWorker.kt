package com.xjtu.toolbox.notification

import android.content.Context
import android.util.Log
import androidx.work.BackoffPolicy
import androidx.work.CoroutineWorker
import androidx.work.Constraints
import androidx.work.Data
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import com.xjtu.toolbox.account.AccountContext
import com.xjtu.toolbox.account.AccountStore
import com.xjtu.toolbox.auth.LoginType
import com.xjtu.toolbox.auth.StaleSessionOperation
import com.xjtu.toolbox.auth.withSessionGuard
import com.xjtu.toolbox.dev.DemoOptions
import com.xjtu.toolbox.library.AppLibrarySession
import com.xjtu.toolbox.library.LibraryApi
import com.xjtu.toolbox.library.MyBookingInfo
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.util.concurrent.TimeUnit

private const val TAG = "LibraryReminder"

/**
 * 到点了去问一次图书馆：那件必须做的事做了没有。
 *
 * **必须现查，不能凭 App 自己记的状态判断**：学生完全可能走到闸机前刷卡签到，
 * 这件事 App 一无所知。只有 `getMyBooking` 现在还把「入馆签到」列为可做操作，
 * 才说明真的还没签。做过了就悄悄退出，一条通知也不发。
 */
class LibraryReminderWorker(
    context: Context,
    params: WorkerParameters,
) : CoroutineWorker(context, params) {

    override suspend fun doWork(): Result {
        if (!ReminderStore.isEnabled(ReminderKind.LIBRARY)) return Result.success()

        val action = inputData.getString(KEY_ACTION) ?: return Result.success()
        val attempt = inputData.getInt(KEY_ATTEMPT, 1)

        val owner = AccountStore().activeAccountId() ?: return Result.success()
        if (inputData.getString(KEY_ACCOUNT)?.let { it != owner } == true) return Result.success()
        val generation = DemoOptions.generation
        if (DemoOptions.isActive()) return Result.retry()

        try {
            withContext(Dispatchers.IO) { checkBooking(owner, generation, action, attempt) }
        } catch (_: StaleSessionOperation) {
            return if (generation != DemoOptions.generation) Result.retry() else Result.success()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            // 座位有硬截止时间，过了就没意义：重试几次还不行就放弃，不无限重试
            if (runAttemptCount >= MAX_ERROR_RETRIES) {
                Log.w(TAG, "查预约连续失败，放弃这一次提醒：${e.message}")
                return Result.success()
            }
            Log.w(TAG, "查预约失败，稍后重试：${e.message}")
            return Result.retry()
        }
        return if (generation != DemoOptions.generation) Result.retry() else Result.success()
    }

    private suspend fun checkBooking(owner: String, generation: Long, action: String, attempt: Int) {
        HeadlessSessions.manager() ?: return
        val current = DemoOptions.captureNormalSession()
        fun ownsCheck() = current() && generation == DemoOptions.generation && AccountContext.activeAccountId == owner &&
            ReminderStore.isEnabled(ReminderKind.LIBRARY)
        withSessionGuard(::ownsCheck) {
            val site = HeadlessSessions.site(LoginType.LIBRARY) ?: return@withSessionGuard
            val decision = LibraryReminderPlan.check(action, attempt, ::ownsCheck) {
                LibraryApi(AppLibrarySession(site)).fetchMyBooking()
            } ?: return@withSessionGuard
            DemoOptions.publishIfCurrent(generation) {
                if (ownsCheck()) publishBooking(decision, owner)
            }
        }
    }

    private fun publishBooking(decision: LibraryReminderPlan.Decision, owner: String) {
        val booking = decision.booking
        val app = applicationContext
        // 顺带告诉自动勿扰：到点一查发现已经在闸机签过到（「使用中」）就该开了，离馆了就该关
        com.xjtu.toolbox.library.LibraryStatus.publishPresence(app, booking, owner)
        val pending = decision.action
        if (pending == null) {
            ReminderNotifier.cancelLibrary(app)
            return
        }
        ReminderNotifier.notifyLibrary(app, owner, pending, booking?.seatId)
        decision.next?.let { LibraryReminderScheduler.scheduleNext(app, it, owner) }
    }

    companion object {
        const val KEY_ACTION = "action"
        const val KEY_ACCOUNT = "library_reminder_account"
        const val KEY_ATTEMPT = "attempt"
        const val ACTION_CHECK_IN = LibraryReminderPlan.CHECK_IN
        const val ACTION_RETURN = LibraryReminderPlan.RETURN

        /** 退出演示后补发被撤下的通知：现查预约，还有哪项待签就发哪项。 */
        const val ACTION_RESTORE = LibraryReminderPlan.RESTORE

        internal fun pendingAction(action: String, pending: Set<String>): String? =
            LibraryReminderPlan.pendingAction(action, pending)

        /** 中途返回最多复查这么多轮；配合 [LibraryReminderScheduler.RETURN_INTERVAL_MINUTES] 约 4 小时封顶。 */
        const val MAX_RETURN_CHECKS = LibraryReminderPlan.MAX_RETURN_CHECKS

        /** 查预约出错时最多重试几次（退避 10 秒起线性增长，几分钟内放弃）。 */
        const val MAX_ERROR_RETRIES = LibraryReminderPlan.MAX_ERROR_RETRIES
    }
}

/**
 * 「人还在不在馆」的后台确认：自动勿扰记着在馆时，30 分钟一轮的兜底任务（[DynamicScheduleWatchdogWorker]）
 * 顺带现查一次预约。离馆了就把勿扰还原；查到还是「使用中」就给在馆状态续期。
 * 查不到（断网、掉登录）什么也不做，等在馆状态过期自己还原（见 [AutoDndScheduler.LIBRARY_STALE_MS]）。
 */
internal object LibraryPresenceCheck {
    suspend fun run(context: Context) {
        if (!AutoDndScheduler.isLibraryInsideRecorded(context)) return
        if (DemoOptions.isActive()) return
        val owner = AccountStore().activeAccountId() ?: return
        try {
            LibraryBookingProbe.fetch(context, owner)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.w(TAG, "在馆确认没查到预约，等它自己过期：${e.message}")
        }
    }
}

/**
 * 按当前预约状态排 / 撤图书馆提醒。
 *
 * 入口只有一个：页面每次拿到新的「我的预约」就调一次 [sync]。预约、换座、
 * 中途离开、签到完成全都会经过那里，不必在每个动作后各挂一段排程逻辑。
 */
object LibraryReminderScheduler {

    private const val UNIQUE_CHECK_IN = "library_check_in"
    private const val UNIQUE_RETURN = "library_return"
    private const val WORK_TAG = "library_reminders"

    internal const val RETURN_INTERVAL_MINUTES = LibraryReminderPlan.RETURN_INTERVAL_MINUTES

    internal fun isMealTime(minuteOfDay: Int) = LibraryReminderPlan.isMealTime(minuteOfDay)

    internal fun returnDelayMinutes(minuteOfDay: Int) = LibraryReminderPlan.returnDelayMinutes(minuteOfDay)

    fun sync(context: Context, booking: MyBookingInfo?, owner: String? = AccountStore().activeAccountId()) {
        val app = context.applicationContext
        val wm = WorkManager.getInstance(app)
        if (!ReminderStore.isEnabled(ReminderKind.LIBRARY)) {
            wm.cancelAllWorkByTag(WORK_TAG)
            wm.cancelUniqueWork(UNIQUE_CHECK_IN)
            wm.cancelUniqueWork(UNIQUE_RETURN)
            ReminderNotifier.cancelLibrary(app)
            return
        }

        if (owner == null || owner != AccountStore().activeAccountId()) return
        val checkInWork = "$UNIQUE_CHECK_IN:$owner"
        val returnWork = "$UNIQUE_RETURN:$owner"
        val checks = LibraryReminderPlan.initial(booking)
        if (checks.isEmpty()) ReminderNotifier.cancelLibrary(app)
        if (checks.none { it.action == LibraryReminderPlan.CHECK_IN }) {
            wm.cancelUniqueWork(checkInWork)
            wm.cancelUniqueWork("$checkInWork:last")
        }
        if (checks.none { it.action == LibraryReminderPlan.RETURN }) wm.cancelUniqueWork(returnWork)
        // KEEP preserves the original countdown when a page refresh observes the same booking.
        for (check in checks) {
            val name = if (check.action == LibraryReminderPlan.CHECK_IN) checkInWork else returnWork
            wm.enqueueUniqueWork(name, ExistingWorkPolicy.KEEP,
                request(check.action, check.attempt, check.delayMinutes, owner))
        }
    }

    /** 单独的唯一任务，不碰签到 / 返座那两条的 KEEP 倒计时。 */
    internal fun scheduleRestore(context: Context, owner: String) {
        WorkManager.getInstance(context.applicationContext).enqueueUniqueWork(
            "library_restore:$owner",
            ExistingWorkPolicy.REPLACE,
            request(LibraryReminderWorker.ACTION_RESTORE, 1, 0, owner),
        )
    }

    internal fun scheduleNext(context: Context, check: LibraryReminderPlan.Check, owner: String) {
        val last = check.action == LibraryReminderPlan.CHECK_IN
        WorkManager.getInstance(context.applicationContext).enqueueUniqueWork(
            if (last) "$UNIQUE_CHECK_IN:$owner:last" else "$UNIQUE_RETURN:$owner",
            if (last) ExistingWorkPolicy.KEEP else ExistingWorkPolicy.REPLACE,
            request(check.action, check.attempt, check.delayMinutes, owner),
        )
    }

    private fun request(action: String, attempt: Int, delayMinutes: Long, owner: String) =
        OneTimeWorkRequestBuilder<LibraryReminderWorker>()
            .addTag(WORK_TAG)
            .setInitialDelay(delayMinutes, TimeUnit.MINUTES)
            .setBackoffCriteria(BackoffPolicy.LINEAR, LibraryReminderPlan.BACKOFF_SECONDS, TimeUnit.SECONDS)
            .setInputData(
                Data.Builder()
                    .putString(LibraryReminderWorker.KEY_ACTION, action)
                    .putInt(LibraryReminderWorker.KEY_ATTEMPT, attempt)
                    .putString(LibraryReminderWorker.KEY_ACCOUNT, owner)
                    .build()
            )
            // 只要网络，不要 batteryNotLow：座位是有硬截止时间的，
            // 低电量时推迟半小时等于这条提醒作废。
            .setConstraints(
                Constraints.Builder()
                    .setRequiredNetworkType(NetworkType.CONNECTED)
                    .build()
            )
            .build()
}
