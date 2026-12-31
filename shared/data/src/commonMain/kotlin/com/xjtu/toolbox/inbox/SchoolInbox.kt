package com.xjtu.toolbox.inbox

import kotlinx.coroutines.IO
import com.xjtu.toolbox.auth.read
import com.xjtu.toolbox.auth.SiteChannel
import com.xjtu.toolbox.auth.CasRequest
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonObject
import kotlin.time.Clock

/** 学校收纳。通过一网通办站点自动续登和重放请求。 */
object SchoolInbox {
    const val TTL_MS = SchoolInboxCore.TTL_MS

    private val core = SchoolInboxCore()

    fun isDue(account: String?, now: Long = Clock.System.now().toEpochMilliseconds()) = core.isDue(account, now)

    suspend fun refresh(
        site: SiteChannel,
        account: String?,
        publishIfCurrent: (() -> Unit) -> Unit = { it() },
    ) = withContext(Dispatchers.IO) {
        core.refresh(transport(site), account, publishIfCurrent)
    }

    suspend fun refreshTodos(site: SiteChannel, account: String?) = withContext(Dispatchers.IO) {
        core.refreshTodos(transport(site), account)
    }

    internal fun parseMessages(root: JsonObject): List<InboxItem> = core.parseMessages(root)
    internal fun parseTodos(root: JsonObject): List<InboxItem> = core.parseTodos(root)

    internal fun transport(site: SiteChannel) = SchoolInboxTransport { endpoint ->
        val reply = site.read(CasRequest(endpoint.url))
        SchoolInboxResponse(reply.code, if (reply.isSuccessful) reply.text else "")
    }
}
