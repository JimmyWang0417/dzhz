@file:OptIn(kotlin.uuid.ExperimentalUuidApi::class)

package com.xjtu.toolbox.harmony

import com.xjtu.toolbox.agent.AgentForward
import com.xjtu.toolbox.inbox.InboxStore
import com.xjtu.toolbox.nav.AppRoute
import com.xjtu.toolbox.nav.XjtuDeepLink
import com.xjtu.toolbox.notification.NoticeActions
import com.xjtu.toolbox.notification.NoticePresentation
import com.xjtu.toolbox.notification.Notification
import kotlinx.coroutines.*
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlin.uuid.Uuid

/** A Want carries only a random reference. Expired or forged references open the public list. */
internal class NoticeDelivery(private val agent: PhoneAgent) {
    private val id = NoticePresentation.ID.toString()
    private val state get() = NoticeWatchBinding.state
    private val actions = NoticeActions { Uuid.random().toString() }
    private var requesting = false
    private var revision = 0L

    suspend fun requestPermission(result: (Boolean) -> Unit) {
        if (requesting || !agent.isCurrentAccount()) return
        requesting = true
        try {
            val granted = try { Host.call("textNoticePermission", "") == "enabled" } catch (_: HostError) { false }
            if (agent.isCurrentAccount()) result(granted)
        } finally {
            requesting = false
        }
    }

    fun apply(scope: CoroutineScope, enabled: Boolean) {
        if (!agent.isCurrentAccount()) return
        revision++
        actions.replace(null)
        Host.post("scheduleNoticeCancel", id)
        if (enabled) scope.launch {
            try {
                NoticeWatchBinding.refresh(agent.accountId.ifEmpty { null }, agent::isCurrentAccount, this@NoticeDelivery, true)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                if (agent.isCurrentAccount()) Host.notify("通知刷新失败，请稍后重试")
            }
        }
    }

    suspend fun publish(items: List<Notification>) = withContext(Dispatchers.Main) {
        val expected = revision
        fun current() = expected == revision && agent.isCurrentAccount() && state.enabled
        if (items.isEmpty() || !current()) return@withContext
        try {
            if (Host.call("textNoticeStatus", "") != "enabled" || !current()) return@withContext
            val tags = if (state.aiTagsEnabled) agent.noticeLabels(items) { current() && state.aiTagsEnabled } else emptyMap()
            if (!current()) return@withContext
            val batch = NoticePresentation.from(items, tags) ?: return@withContext
            val base = XjtuDeepLink.linkFor(AppRoute.Notification) ?: return@withContext
            val next = actions.prepare(base, batch)
            val body = buildJsonObject {
                put("title", batch.title)
                put("detail", batch.text)
                put("expandedText", batch.lines.joinToString("\n"))
                put("clickUri", next.click)
                put("actionUri", next.ask)
                put("actionLabel", NoticePresentation.ASK)
            }
            Host.call("textNoticePublish", id, body.toString(), enqueueWith = { enqueue ->
                mobileAccounts.withIdentityLock {
                    if (current()) {
                        actions.replace(next)
                        enqueue()
                    }
                }
            })
        } catch (_: HostError) {
            // The inbox and the homepage have already received the batch.
        }
    }

    fun handle(uri: String, open: (AppRoute) -> Unit, draft: (AgentForward) -> Unit): Boolean {
        if (!agent.isCurrentAccount() || !state.enabled) return false
        val target = actions.consume(uri) ?: return false
        if (uri == target.ask) {
            val account = agent.accountId
            if (account.isNotEmpty()) InboxStore.markRead(target.batch.inboxIds, account)
            draft(AgentForward.notices(target.batch.shown))
        } else {
            open(target.batch.singleLink?.let { AppRoute.Browser(it) } ?: AppRoute.Notification)
        }
        return true
    }
}
