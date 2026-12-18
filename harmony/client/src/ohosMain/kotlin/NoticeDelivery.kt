@file:OptIn(kotlin.uuid.ExperimentalUuidApi::class)

package com.xjtu.toolbox.harmony

import com.xjtu.toolbox.agent.AgentForward
import com.xjtu.toolbox.inbox.InboxStore
import com.xjtu.toolbox.nav.AppRoute
import com.xjtu.toolbox.nav.noticeCardRoute
import com.xjtu.toolbox.nav.XjtuDeepLink
import com.xjtu.toolbox.notification.NoticeActions
import com.xjtu.toolbox.notification.NoticePresentation
import com.xjtu.toolbox.notification.Notification
import com.xjtu.toolbox.notification.NoticeHandoff
import com.xjtu.toolbox.notification.NoticeWatchSchedule
import kotlinx.coroutines.*
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlin.uuid.Uuid

/** A Want carries only a random reference. Expired or forged references open the public list. */
internal class NoticeDelivery(private val agent: PhoneAgent, private val scope: CoroutineScope) {
    private val id = NoticePresentation.ID.toString()
    private val state get() = NoticeWatchBinding.state
    private val actions = NoticeActions { Uuid.random().toString() }
    private val handoff by lazy { NoticeHandoff.forOwner(agent.accountId.ifEmpty { null }) }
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

    suspend fun schedule(report: Boolean) {
        if (!agent.isCurrentAccount()) return
        val expected = revision
        fun current() = expected == revision && agent.isCurrentAccount()
        try {
            val plan = withContext(Dispatchers.IO) { NoticeWatchBinding.plan() }
            if (!agent.isCurrentAccount()) return
            val request = buildJsonObject {
                put("periodic", NoticeWorkIds.PERIODIC)
                put("initial", NoticeWorkIds.INITIAL)
                put("enabled", plan != NoticeWatchSchedule.Plan.OFF)
                put("first", plan == NoticeWatchSchedule.Plan.PERIODIC_AND_INITIAL)
                put("interval", NoticeWatchSchedule.INTERVAL_MS)
            }
            val result = Host.call("deferredSchedule", "", request.toString(), enqueueWith = { enqueue ->
                mobileAccounts.withIdentityLock { if (current()) enqueue() }
            })
            if (report && result != "ok" && current()) Host.notify("系统未能更新后台提醒计划")
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            if (report && current()) Host.notify("系统未能更新后台提醒计划")
        }
    }

    fun apply(enabled: Boolean) {
        if (!agent.isCurrentAccount()) return
        val expected = ++revision
        Host.post("updateForms", "")
        runCatching { handoff.clear() }
        actions.replace(null)
        Host.post("scheduleNoticeCancel", id)
        scope.launch {
            schedule(report = true)
            if (!enabled || revision != expected || !agent.isCurrentAccount()) return@launch
            try {
                NoticeWatchBinding.refresh(agent.accountId.ifEmpty { null }, { expected == revision && agent.isCurrentAccount() }, this@NoticeDelivery, true)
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
            val next = noticeTarget(batch)
            val body = noticePayload(next)
            runCatching { handoff.clear() }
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
        if (!agent.isCurrentAccount()) return false
        if (uri.startsWith("form:")) {
            val entry = runCatching { state.card().resolve(uri.removePrefix("form:")) }.getOrNull()
            open(entry.noticeCardRoute())
            return true
        }
        if (!state.enabled) return false
        if (!uri.startsWith(XjtuDeepLink.linkFor(AppRoute.Notification) + "?ref=")) return false
        val target = actions.consume(uri) ?: runCatching { handoff.consume(uri) }.getOrNull() ?: return false
        if (uri == target.ask) {
            val account = agent.accountId
            if (account.isNotEmpty()) runCatching { InboxStore.markRead(target.batch.inboxIds, account) }
            draft(AgentForward.notices(target.batch.shown))
        } else {
            open(target.batch.singleLink?.let { AppRoute.Browser(it) } ?: AppRoute.Notification)
        }
        return true
    }
}


internal fun noticeTarget(batch: NoticePresentation) = NoticeActions { Uuid.random().toString() }
    .prepare(checkNotNull(XjtuDeepLink.linkFor(AppRoute.Notification)), batch)

internal fun noticePayload(next: NoticeActions.Target) = buildJsonObject {
    put("title", next.batch.title)
    put("detail", next.batch.text)
    put("expandedText", next.batch.lines.joinToString("\n"))
    put("clickUri", next.click)
    put("actionUri", next.ask)
    put("actionLabel", NoticePresentation.ASK)
}
