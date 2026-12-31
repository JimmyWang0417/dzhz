package com.xjtu.toolbox.inbox

import com.xjtu.toolbox.auth.AccountSwitchedException
import com.xjtu.toolbox.auth.SilentReAuth
import com.xjtu.toolbox.error.AuthenticationCancelled
import com.xjtu.toolbox.error.SiteAuthenticationDeferred
import com.xjtu.toolbox.library.MyBookingInfo
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext

/** 手动下拉允许交互，首页和从事务网页返回时只静默刷新。 */
internal class SchoolInboxSource(
    private val connect: suspend (account: String?, interactive: Boolean) -> SchoolInboxTransport?,
    private val dispatcher: CoroutineDispatcher,
    private val requeryLibraryBooking: (suspend () -> Unit)? = null,
    private val requeryHomework: (suspend () -> Unit)? = null,
    private val silent: Boolean = false,
    private val publishIfCurrent: (() -> Unit) -> Unit = { it() },
    private val core: SchoolInboxCore = SchoolInboxCore(),
    /** 设备此刻有没有网。断网不是学校那边的问题，不记失败，网络回来就能再试。 */
    private val online: () -> Boolean,
) : InboxSource {
    override suspend fun refresh(account: String?) {
        if (silent) refreshSilently(account) else fetch(account)
    }

    /** 后台拉一轮。没拿到学校消息就记下时间，歇够了再试，不然每次刷新首页都要重新登录一次。 */
    private suspend fun refreshSilently(account: String?) {
        if (!core.isSilentlyDue(account)) return
        try {
            val attempted = withContext(SilentReAuth()) { fetch(account) }
            if (attempted && core.isDue(account)) markFailure(account)
        } catch (e: CancellationException) {
            throw e
        } catch (e: AccountSwitchedException) {
            throw e
        } catch (e: Exception) {
            // 等短信验证、站点冷却只是登录往后推，不歇半小时：验证完或冷却过了，下一次刷新就能取
            if (e !is SiteAuthenticationDeferred) markFailure(account)
            throw e
        }
    }

    private fun markFailure(account: String?) {
        if (online()) core.markSilentFailure(account)
    }

    /** 没有可用的会话时返回 false。 */
    private suspend fun fetch(account: String?): Boolean {
        val transport = connect(account, !silent) ?: return false
        withContext(dispatcher) { core.refresh(transport, account, publishIfCurrent) }
        return true
    }

    override suspend fun refreshSchoolTodos(account: String?) {
        val transport = connect(account, false) ?: return
        withContext(dispatcher) { core.refreshTodos(transport, account, publishIfCurrent) }
    }

    override fun isDue(account: String?, now: Long): Boolean =
        if (silent) core.isSilentlyDue(account, now) else core.isDue(account, now)

    override suspend fun afterRefresh(data: InboxData) {
        // 有座位待办时顺带现查一次，签过到的马上消失；作业同理，在电脑或学堂网页上交的只有现查才知道
        try {
            if (!data.todos[InboxCategories.LIBRARY].isNullOrEmpty()) requeryLibraryBooking?.invoke()
            if (!data.todos[InboxCategories.LMS].isNullOrEmpty()) requeryHomework?.invoke()
        } catch (e: Exception) {
            // 用户取消了登录验证：剩下的不再查，否则又弹一次
            if (e !is AuthenticationCancelled) throw e
        }
    }
}


/** 仅在成功且可识别为空页时，才允许清除已有座位任务。 */
suspend fun refreshInboxBooking(
    query: suspend () -> Result<MyBookingInfo?>,
    publish: (MyBookingInfo?) -> Unit,
) {
    currentCoroutineContext().ensureActive()
    val booking = try {
        query().getOrThrow()
    } catch (cancel: CancellationException) {
        throw cancel
    } catch (switched: AccountSwitchedException) {
        throw switched
    } catch (_: Exception) {
        currentCoroutineContext().ensureActive()
        return
    }
    currentCoroutineContext().ensureActive()
    publish(booking)
}
