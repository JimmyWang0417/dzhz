@file:OptIn(kotlin.uuid.ExperimentalUuidApi::class)

package com.xjtu.toolbox.harmony

import com.xjtu.toolbox.account.AccountStore
import com.xjtu.toolbox.community.backgroundCommunityReader
import com.xjtu.toolbox.notification.CommunityWatch
import com.xjtu.toolbox.community.CommunityActivityKind
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.collectLatest
import com.xjtu.toolbox.community.SecureGithubSession
import com.xjtu.toolbox.agent.AgentForward
import com.xjtu.toolbox.inbox.InboxStore
import com.xjtu.toolbox.inbox.acknowledgeNotification
import com.xjtu.toolbox.inbox.notificationRoute
import com.xjtu.toolbox.nav.AppRoute
import com.xjtu.toolbox.nav.XjtuDeepLink
import com.xjtu.toolbox.notification.AutoQuietPolicy
import com.xjtu.toolbox.notification.NoticeActions
import com.xjtu.toolbox.notification.NoticePresentation
import com.xjtu.toolbox.notification.Notification
import com.xjtu.toolbox.notification.NoticeHandoff
import com.xjtu.toolbox.notification.NoticeWatchSchedule
import com.xjtu.toolbox.plugin.PluginQuietRequests
import kotlin.time.Clock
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
    private val permissionLock = Mutex()
    private var revision = 0L

    suspend fun requestPermission(result: (Boolean) -> Unit) = permissionLock.withLock {
        if (!agent.isCurrentAccount()) return@withLock
        val granted = try { Host.call("textNoticePermission", "") == "enabled" } catch (_: HostError) { false }
        if (agent.isCurrentAccount()) result(granted)
    }

    val campus = CampusReminderBinding(agent)
    private val community by lazy { CommunityWatch() }
    private val subscriptionChanges = MutableStateFlow(0L)

    private val subscriptionLock = Mutex()
    val subscriptions = MutableStateFlow<Set<CommunityActivityKind>>(emptySet())

    fun subscribe(kind: CommunityActivityKind, enabled: Boolean) {
        scope.launch {
            subscriptionLock.withLock {
                if (!agent.isCurrentAccount()) return@withLock
                try {
                    withContext(Dispatchers.IO) { community.setEnabled(kind, enabled) }
                    subscriptionChanges.value++
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (_: Exception) {
                    if (agent.isCurrentAccount()) Host.notify("社区提醒设置保存失败")
                }
            }
        }
    }

    suspend fun observeCommunity() {
        subscriptionChanges.collectLatest { revision ->
            if (!agent.isCurrentAccount()) return@collectLatest
            try {
                val login = withContext(Dispatchers.IO) {
                    subscriptions.value = community.switches()
                    if (subscriptions.value.isNotEmpty() && CommunityWatch.eligibleAccount(agent.accountId) != null)
                        SecureGithubSession.available()?.login else null
                }
                suspend fun reconcile(signedIn: Boolean?) {
                    val task = withContext(Dispatchers.IO) { community.registration(agent.accountId, signedIn) } ?: return
                    if (!agent.isCurrentAccount()) return
                    try {
                        val result = Host.call("deferredSchedule", "", encodeDeferredTasks(listOf(task)), enqueueWith = { enqueue ->
                            mobileAccounts.withIdentityLock { if (agent.isCurrentAccount()) enqueue() }
                        })
                        if (result != "ok" && agent.isCurrentAccount()) Host.notify("系统未能更新后台提醒计划")
                    } catch (_: HostError) {
                        if (agent.isCurrentAccount()) Host.notify("系统未能更新后台提醒计划")
                    }
                }
                if (login == null) reconcile(null) else login.collect { reconcile(it != null) }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                if (revision != 0L && agent.isCurrentAccount()) Host.notify("系统未能更新后台提醒计划")
            }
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
            val quiet = withContext(Dispatchers.IO) { bulletinQuietSnapshot(agent.accountId, items) }
            if (!current()) return@withContext
            val body = noticePayload(next, quiet.deadline(campusEnabled = bulletinQuietChanges.value))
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
        if (!agent.isCurrentAccount()) return true
        val account = agent.accountId.takeIf { it.isNotEmpty() }
        if (uri == target.ask) {
            if (account != null) runCatching { InboxStore.markRead(target.batch.inboxIds, account) }
            if (agent.isCurrentAccount()) draft(AgentForward.notices(target.batch.shown))
        } else {
            val route = target.batch.notificationRoute()
            if (account != null) runCatching { route.acknowledgeNotification(account) }
            if (agent.isCurrentAccount()) open(route)
        }
        return true
    }
}


internal fun noticeTarget(batch: NoticePresentation) = NoticeActions { Uuid.random().toString() }
    .prepare(checkNotNull(XjtuDeepLink.linkFor(AppRoute.Notification)), batch)

private data class BulletinQuietSnapshot(val important: Boolean, val campusUntil: Long?) {
    fun deadline(campusEnabled: Boolean = true): Long? {
        if (important) return null
        val nowMs = Clock.System.now().toEpochMilliseconds()
        return AutoQuietPolicy.combineBulletinDeadlines(
            nowMs, important, campusUntil.takeIf { campusEnabled }, PluginQuietRequests.focusUntilMs(nowMs),
        )
    }
}

private fun bulletinQuietSnapshot(owner: String?, items: List<Notification>): BulletinQuietSnapshot = runCatching {
    val data = InboxStore.readForWidget(owner)
    val important = items.any { (data.importance["notice:${it.link}"] ?: 0) >= com.xjtu.toolbox.inbox.InboxRules.IMPORTANCE_MEDIUM }
    BulletinQuietSnapshot(important, runCatching { quietForBulletin(owner, important) }.getOrNull())
}.getOrElse { BulletinQuietSnapshot(important = true, campusUntil = null) }

private fun noticePayload(next: NoticeActions.Target, quietUntil: Long?) = buildJsonObject {
    quietUntil?.let { put("quietUntil", it) }
    put("title", next.batch.title)
    put("detail", next.batch.text)
    put("expandedText", next.batch.lines.joinToString("\n"))
    put("clickUri", next.click)
    put("actionUri", next.ask)
    put("actionLabel", NoticePresentation.ASK)
}

internal val deferredHandlers: Map<Int, suspend (Int) -> String> =
    NoticeWatchSchedule.tasks(NoticeWatchSchedule.Plan.OFF).associate { it.id to ::collectNoticeWork } +
        (CommunityWatch.ID to ::collectCommunityWork) +
        com.xjtu.toolbox.notification.LibraryReminderDeadline.ids.associateWith { ::collectLibraryWork } +
        com.xjtu.toolbox.notification.CampusWatch.entries.associate { it.taskId to ::collectCampusWork } +
        (com.xjtu.toolbox.agent.PidaiDeferredPayload.WORK_ID to ::collectPidaiWork) +
        (WebDavAutoSyncWork.WORK_ID to ::collectWebDavSyncWork) +
        swipeDeferredHandlers

private suspend fun collectCommunityWork(id: Int): String = withContext(Dispatchers.IO) {
    val watch = CommunityWatch()
    if (id != CommunityWatch.ID || !watch.task().enabled) return@withContext ""
    val accounts = AccountStore()
    val owner = CommunityWatch.eligibleAccount(accounts.activeAccountId()) ?: return@withContext ""
    val reader = backgroundCommunityReader(campusPublicClient.engine) ?: return@withContext ""
    try {
        watch.collect(owner, reader.login, { accounts.activeAccountId() == owner && reader.isCurrent() }, reader::activity)
    } finally {
        reader.close()
    }
    "" // Only the shared inbox receives community activity.
}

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
                    put("body", noticePayload(target, bulletinQuietSnapshot(owner, items).deadline()))
                }.toString()
            }
        }
    })
    return if (current()) result else ""
}
