package com.xjtu.toolbox.notification

import android.content.Context
import android.util.Log
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.Data
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.OutOfQuotaPolicy
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import com.xjtu.toolbox.account.AccountContext
import com.xjtu.toolbox.account.AccountStore
import com.xjtu.toolbox.auth.LoginType
import com.xjtu.toolbox.auth.StaleSessionOperation
import com.xjtu.toolbox.auth.withSessionGuard
import com.xjtu.toolbox.dev.DemoOptions
import com.xjtu.toolbox.library.AppLibrarySession
import com.xjtu.toolbox.library.INACTIVE_BOOKING_STATUSES
import com.xjtu.toolbox.library.LibraryApi
import com.xjtu.toolbox.library.LibrarySeatFact
import com.xjtu.toolbox.library.LibrarySeatStore
import com.xjtu.toolbox.library.LibraryStatus
import com.xjtu.toolbox.library.MyBookingInfo
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.withContext
import java.util.concurrent.TimeUnit

private const val TAG = "LibraryArrival"

/**
 * 自动勿扰在后台现查一次预约，状态变了就在本轮任务内刷新勿扰。两种情形共用：
 * - 等人进馆：约好座还没签到，或暂离还没回来，每隔几分钟查一次，签到、取消或过期后停止；
 * - 确认还在馆（[KEY_CONFIRM]）：入座后每半小时问一次。查到暂离就接着等人回来，查不到不连着重试。
 *
 * 只看自动勿扰开没开、有没有授权，和签到提醒的开关无关。
 */
class LibraryArrivalWorker(
    context: Context,
    params: WorkerParameters,
) : CoroutineWorker(context, params) {

    override suspend fun doWork(): Result {
        val app = applicationContext
        if (!LibraryArrivalWatch.wanted(app)) return Result.success()
        val owner = inputData.getString(KEY_ACCOUNT) ?: return Result.success()
        if (AccountStore().activeAccountId() != owner || DemoOptions.isActive()) return Result.success()
        val attempt = inputData.getInt(KEY_ATTEMPT, 1)

        val booking = try {
            LibraryBookingProbe.fetch(app, owner)
        } catch (e: CancellationException) {
            throw e
        } catch (_: StaleSessionOperation) {
            return Result.success()
        } catch (e: Exception) {
            // 查不到（断网、掉登录）不放弃整条：下一轮照查，轮数照样封顶
            Log.w(TAG, "到馆复查没查到预约：${e.message}") // l10n-ignore
            LibraryProbeResult.Failed
        }
        val waiting = when (booking) {
            is LibraryProbeResult.Got -> {
                booking.dndRefresh?.join()
                LibraryArrivalWatch.waiting(booking.booking)
            }
            LibraryProbeResult.Failed -> !inputData.getBoolean(KEY_CONFIRM, false)
            LibraryProbeResult.Skipped -> false
        }
        if (waiting && attempt < LibraryArrivalWatch.MAX_CHECKS) LibraryArrivalWatch.next(app, owner, attempt + 1)
        return Result.success()
    }

    companion object {
        const val KEY_ACCOUNT = "account"
        const val KEY_ATTEMPT = "attempt"
        const val KEY_CONFIRM = "confirm"
    }
}

/**
 * 预约页 / 首页每拿到一份新预约就由 [LibraryStatus.publish] 调 [sync]：要等人进馆就排上，不用等了就撤。
 * 不在前台时由 [DynamicScheduleScheduler] 每次重排调 [ensure]，补上漏掉的那一类。
 */
object LibraryArrivalWatch {
    private const val UNIQUE = "library_arrival"

    /** 两次复查的间隔；签到窗口 30 分钟、暂离 60 分钟，[MAX_CHECKS] 轮约一小时封顶。 */
    internal const val INTERVAL_MINUTES = 3L
    internal const val MAX_CHECKS = 20

    /** 自动勿扰开着且有授权才值得在后台查。 */
    fun wanted(context: Context): Boolean = AutoDndScheduler.isEnabled(context) && AutoDndScheduler.hasAccess(context)

    /** 还在等人进馆：签到按钮缺失时，用预约状态继续复查。 */
    internal fun waiting(booking: MyBookingInfo?): Boolean {
        if (booking == null) return false
        return waiting(booking.statusText, booking.actionUrls.keys)
    }

    private fun waiting(status: String?, actions: Collection<String>): Boolean = when (status) {
        "已预约", "暂离" -> true // l10n-ignore
        "使用中", in INACTIVE_BOOKING_STATUSES -> false // l10n-ignore
        else -> LibraryReminderWorker.ACTION_CHECK_IN in actions || LibraryReminderWorker.ACTION_RETURN in actions
    }

    /** 先约座后授权时，从当前账号最近的预约接上复查。不能把过期预约重新计满一小时。 */
    internal fun resumeAttempt(fact: LibrarySeatFact?, now: Long): Int? {
        if (fact == null || fact.at <= 0 || now < fact.at || !waiting(fact.status, fact.actions)) return null
        val elapsed = (now - fact.at) / TimeUnit.MINUTES.toMillis(INTERVAL_MINUTES)
        return if (elapsed < MAX_CHECKS) elapsed.toInt() + 1 else null
    }

    /** 记着在馆就到点确认，否则接上还没等到的那次入馆；返回下次要醒来确认的时刻。 */
    internal fun ensure(context: Context, owner: String, now: Long): Long? {
        if (!wanted(context)) return null
        val request = if (AutoDndScheduler.isLibraryVisitOpen(context, now, owner)) {
            if (AutoDndScheduler.takeLibraryRefresh(context, now, owner)) confirmRequest(owner) else null
        } else {
            resumeAttempt(LibrarySeatStore.pendingArrival(context, AccountContext.suffixFor(owner)), now)
                ?.let { arrivalRequest(owner, it) }
        }
        if (request != null) {
            WorkManager.getInstance(context.applicationContext)
                .enqueueUniqueWork("$UNIQUE:$owner", ExistingWorkPolicy.KEEP, request)
        }
        return AutoDndScheduler.nextLibraryRefresh(context, now, owner)
    }

    fun sync(context: Context, booking: MyBookingInfo?, owner: String?) {
        if (owner == null || owner != AccountContext.activeAccountId) return
        val app = context.applicationContext
        val name = "$UNIQUE:$owner"
        val wm = WorkManager.getInstance(app)
        if (!wanted(app) || !waiting(booking)) {
            wm.cancelUniqueWork(name)
            return
        }
        // KEEP：页面每刷新一次都会走到这里，不能把正在跑的这一轮重新计数
        wm.enqueueUniqueWork(name, ExistingWorkPolicy.KEEP, arrivalRequest(owner, 1))
    }

    /** 接着排下一轮：当前这一轮跑完才接上（APPEND），不打断自己。 */
    internal fun next(context: Context, owner: String, attempt: Int) {
        WorkManager.getInstance(context.applicationContext)
            .enqueueUniqueWork("$UNIQUE:$owner", ExistingWorkPolicy.APPEND_OR_REPLACE, arrivalRequest(owner, attempt))
    }

    private fun arrivalRequest(owner: String, attempt: Int) = request(owner, attempt, confirm = false)
        .setInitialDelay(INTERVAL_MINUTES, TimeUnit.MINUTES).build()

    /** 由闹钟叫醒后立刻跑，按普通任务排会被省电推迟到确认过期之后。加急的不能带延迟。 */
    private fun confirmRequest(owner: String) = request(owner, 1, confirm = true)
        .setExpedited(OutOfQuotaPolicy.RUN_AS_NON_EXPEDITED_WORK_REQUEST).build()

    private fun request(owner: String, attempt: Int, confirm: Boolean) =
        OneTimeWorkRequestBuilder<LibraryArrivalWorker>()
            .setInputData(
                Data.Builder()
                    .putString(LibraryArrivalWorker.KEY_ACCOUNT, owner)
                    .putInt(LibraryArrivalWorker.KEY_ATTEMPT, attempt)
                    .putBoolean(LibraryArrivalWorker.KEY_CONFIRM, confirm)
                    .build()
            )
            .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build())
}

internal sealed interface LibraryProbeResult {
    data class Got(val booking: MyBookingInfo?, val dndRefresh: Job?) : LibraryProbeResult
    /** 没去查或结果作废：没存密码、演示中、账号换了。 */
    data object Skipped : LibraryProbeResult
    data object Failed : LibraryProbeResult
}

/**
 * 后台现查一次「我的预约」，记下是否在馆，由调用方在本轮任务内等待勿扰刷新。
 * 只认 [owner] 这个账号、只认这一代会话：中途切了账号或进了演示，结果丢掉。
 */
internal object LibraryBookingProbe {
    suspend fun fetch(context: Context, owner: String): LibraryProbeResult = withContext(Dispatchers.IO + com.xjtu.toolbox.auth.SilentReAuth()) {
        val generation = DemoOptions.generation
        HeadlessSessions.manager() ?: return@withContext LibraryProbeResult.Skipped
        val current = DemoOptions.captureNormalSession()
        fun owns() = current() && generation == DemoOptions.generation && AccountContext.activeAccountId == owner
        var result: LibraryProbeResult = LibraryProbeResult.Skipped
        withSessionGuard(::owns) {
            // 静默登不上图书馆：算这一轮没查到，下一轮再试
            val site = HeadlessSessions.site(LoginType.LIBRARY) ?: run {
                result = LibraryProbeResult.Failed
                return@withSessionGuard
            }
            val startedAt = System.currentTimeMillis()
            val booking = LibraryApi(AppLibrarySession(site)).fetchMyBooking().getOrThrow()
            DemoOptions.publishIfCurrent(generation) {
                if (owns() && !LibrarySeatStore.accepts(context, startedAt, AccountContext.suffixFor(owner))) {
                    // 查询期间用户又操作过，这份不作数，下一轮再查
                    result = LibraryProbeResult.Failed
                } else if (owns()) {
                    if (!LibraryArrivalWatch.waiting(booking)) {
                        LibrarySeatStore.markArrivalChecked(context, AccountContext.suffixFor(owner), startedAt)
                    }
                    val refresh = LibraryStatus.publishPresence(context, booking, owner)
                    result = LibraryProbeResult.Got(booking, refresh)
                }
            }
        }
        result
    }
}
