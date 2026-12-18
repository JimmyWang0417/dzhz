package com.xjtu.toolbox.inbox

import com.xjtu.toolbox.auth.AccountSwitchedException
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
    private val silent: Boolean = false,
    private val publishIfCurrent: (() -> Unit) -> Unit = { it() },
    private val core: SchoolInboxCore = SchoolInboxCore(),
) : InboxSource {
    override suspend fun refresh(account: String?) {
        if (silent && !core.isDue(account)) return
        val transport = connect(account, !silent) ?: return
        withContext(dispatcher) { core.refresh(transport, account, publishIfCurrent) }
    }

    override suspend fun refreshSchoolTodos(account: String?) {
        val transport = connect(account, false) ?: return
        withContext(dispatcher) { core.refreshTodos(transport, account, publishIfCurrent) }
    }

    override fun isDue(account: String?, now: Long): Boolean = core.isDue(account, now)

    override suspend fun afterRefresh(data: InboxData) {
        // 有座位待办时顺带现查一次，签过到的马上消失
        if (data.todos[InboxCategories.LIBRARY].isNullOrEmpty()) return
        requeryLibraryBooking?.invoke()
    }
}


/** Only a successful, recognized empty page can clear an existing seat task. */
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
