package com.xjtu.toolbox.inbox

import com.xjtu.toolbox.auth.SiteSession
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonObject
import okhttp3.Request
import kotlin.time.Clock

/** 学校收纳的 JVM 入口。通过一网通办站点自动续登和重放请求。 */
object SchoolInbox {
    const val TTL_MS = SchoolInboxCore.TTL_MS

    private val core = SchoolInboxCore()

    fun isDue(account: String?, now: Long = Clock.System.now().toEpochMilliseconds()) = core.isDue(account, now)

    suspend fun refresh(
        site: SiteSession,
        account: String?,
        publishIfCurrent: (() -> Unit) -> Unit = { it() },
    ) = withContext(Dispatchers.IO) {
        core.refresh(transport(site), account, publishIfCurrent)
    }

    suspend fun refreshTodos(site: SiteSession, account: String?) = withContext(Dispatchers.IO) {
        core.refreshTodos(transport(site), account)
    }

    internal fun parseMessages(root: JsonObject): List<InboxItem> = core.parseMessages(root)
    internal fun parseTodos(root: JsonObject): List<InboxItem> = core.parseTodos(root)

    internal fun transport(site: SiteSession) = SchoolInboxTransport { endpoint ->
        site.executeWithReAuth(Request.Builder().url(endpoint.url).get().build()).use { response ->
            SchoolInboxResponse(response.code, if (response.isSuccessful) response.body.string() else "")
        }
    }
}
