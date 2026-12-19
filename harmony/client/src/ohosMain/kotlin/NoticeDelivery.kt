@file:OptIn(kotlin.uuid.ExperimentalUuidApi::class)

package com.xjtu.toolbox.harmony

import com.xjtu.toolbox.account.AccountStore
import com.xjtu.toolbox.agent.AgentForward
import com.xjtu.toolbox.inbox.InboxStore
import com.xjtu.toolbox.nav.AppRoute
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
            val request = encodeDeferredTasks(NoticeWatchSchedule.tasks(plan))
            val result = Host.call("deferredSchedule", "", request, enqueueWith = { enqueue ->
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
        Host.post("updateForms", "NoticeCard")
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
            val body = withContext(Dispatchers.IO) { noticePayload(next, agent.accountId, items) }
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
            val route = launcherTarget(uri.removePrefix("form:"), agent.accountId.ifBlank { null })
            if (agent.isCurrentAccount()) open(route)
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

internal fun noticePayload(next: NoticeActions.Target, owner: String?, items: List<Notification>) = buildJsonObject {
    val quiet = runCatching {
        val data = InboxStore.readForWidget(owner)
        val important = items.any { (data.importance["notice:${it.link}"] ?: 0) >= com.xjtu.toolbox.inbox.InboxRules.IMPORTANCE_MEDIUM }
        quietForBulletin(owner, important)
    }.getOrDefault(false)
    put("quiet", quiet)
    put("title", next.batch.title)
    put("detail", next.batch.text)
    put("expandedText", next.batch.lines.joinToString("\n"))
    put("clickUri", next.click)
    put("actionUri", next.ask)
    put("actionLabel", NoticePresentation.ASK)
}

internal val deferredHandlers: Map<Int, suspend (Int) -> String> =
    NoticeWatchSchedule.tasks(NoticeWatchSchedule.Plan.OFF).associate { it.id to ::collectNoticeWork }

private suspend fun collectNoticeWork(id: Int): String {
    val plan = NoticeWatchBinding.plan()
    if (NoticeWatchSchedule.tasks(plan).none { it.id == id && it.enabled }) return ""
    // Read only the active row key. Never load a password, initialize a session or request a login.
    val accounts = AccountStore()
    val owner = accounts.activeAccountId()
    fun current() = accounts.activeAccountId() == owner && NoticeWatchSchedule.enabled(NoticeWatchBinding.state)
    var result = buildJsonObject { put("form", "NoticeCard") }.toString()
    NoticeWatchBinding.refresh(owner, ::current, notifications = null, background = { items ->
        val batch = NoticePresentation.from(items)
        if (batch != null && current()) {
            val target = noticeTarget(batch)
            NoticeHandoff.forOwner(owner).save(target)
            if (current()) {
                result = buildJsonObject {
                    put("form", "NoticeCard")
                    put("id", NoticePresentation.ID)
                    put("body", noticePayload(target, owner, items))
                }.toString()
            }
        }
    })
    return if (current()) result else ""
}
