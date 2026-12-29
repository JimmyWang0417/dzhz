package com.xjtu.toolbox.bulletin

import com.xjtu.toolbox.data.l10n.DataStrings
import androidx.compose.runtime.*
import com.xjtu.toolbox.account.AccountContext
import com.xjtu.toolbox.feedback.FeedbackApi
import com.xjtu.toolbox.feedback.FeedbackStore
import com.xjtu.toolbox.inbox.InboxCategories
import com.xjtu.toolbox.inbox.InboxStore
import com.xjtu.toolbox.inbox.OwnInbox
import com.xjtu.toolbox.nav.AppRoute
import com.xjtu.toolbox.platform.showBriefMessage
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.first
import kotlin.time.Clock

/** The public feed is device-wide. Only inbox mutations belong to the active account. */
@Stable
class MobileBulletins(
    private val version: String,
    private val code: Int,
    private val scope: CoroutineScope,
    private val openUrl: (String) -> Unit,
    private val openUpdate: ((String?) -> Unit)? = null,
    private val synthetic: () -> Bulletin? = { null },
    private val dismissUpdate: (String) -> Unit = {},
    private val commit: (() -> Unit) -> Unit = { it() },
    private val fetch: suspend (String) -> BulletinApi.FetchResult? = BulletinApi::fetch,
    private val vote: suspend (String, List<String>) -> Unit = { id, selected ->
        FeedbackApi.vote(id, selected, FeedbackStore.anonId())
    },
    private val updates: MobileUpdates? = null,
) {
    val history = BulletinHistorySource(
        version, code, hasUpdater = openUpdate != null, updates = updates, commit = commit,
    ) { fetch(version)?.rawJson }
    private val store = BulletinStore()
    private var items = emptyList<Bulletin>()
    var visible by mutableStateOf<List<Bulletin>>(emptyList())
        private set
    private var dialog by mutableStateOf<Bulletin?>(null)
    private val show = mutableStateOf(false)
    val showing get() = show.value && dialog != null

    suspend fun refresh() {
        if (updates?.isCurrent() == false) return
        items = runCatching { store.peekCached() }.getOrDefault(emptyList())
        updateHero()
        updates?.check(onlyIfUnchecked = true)
        if (updates?.isCurrent() == false) return
        val result = try {
            store.refreshFeed(version, code, commit = { write ->
                commit { if (updates?.isCurrent() != false) write() }
            }) { fetch(version)?.rawJson }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            null
        }
        currentCoroutineContext().ensureActive()
        if (updates?.isCurrent() == false) return
        // A competing detail/history refresh may already have committed a newer feed.
        commit {
            val latest = result?.items ?: runCatching { store.cachedJson?.let(BulletinRules::parseFeedOrNull) }
                .getOrNull() ?: return@commit
            items = latest
            syncInbox()
        }
    }

    /** 切号后只用缓存同步新账号的收纳，不触发启动弹窗或网络请求。 */
    fun reconcileInboxForAccount() = commit {
        if (updates?.isCurrent() == false) return@commit
        items = store.peekCached()
        syncInbox()
        updateHero()
    }

    private fun syncInbox() {
        val active = applicable().filterNot { it.isPoll }
        InboxStore.replace(InboxCategories.BULLETIN, active.map(OwnInbox::bulletin))
        BulletinFeed.restoreForcedInInbox(active)
        BulletinFeed.absorbInboxClears(store, active, includeForced = false)
        val seen = store.dismissedIds + store.ackedIds
        InboxStore.markRead(active.filter { it.id in seen }.map { it.inboxId })
    }

    /** Android checks for app updates between refreshing the feed and picking a single dialog. */
    fun finishLaunch() {
        if (updates?.isCurrent() == false) return
        updateHero()
        BulletinRules.pickLaunchDialog(visible)?.let(::present)
    }

    private fun applicable(): List<Bulletin> {
        val now = Clock.System.now()
        updates?.let { policy -> return items.mapNotNull { policy.applicable(it, now) } }
        return items.filter { BulletinRules.isActive(it, now, version, code) }
            .map { BulletinRules.resolveForVersion(it, version) }
            .filter { openUpdate != null || !it.requiresUpdater() }
    }

    fun updateHero() {
        val active = applicable()
        val extra = if (updates == null) synthetic()
            else updates.synthetic()?.takeUnless { item ->
                active.any { it.requiresUpdater() && it.level.rank >= item.level.rank }
            }
        visible = BulletinFeed.visible(store, active, listOfNotNull(extra), version, code)
    }

    suspend fun observeInbox() = coroutineScope {
        updates?.let { policy ->
            launch {
                policy.status.collect {
                    if (!policy.isCurrent()) return@collect
                    commit {
                        if (items.isNotEmpty()) syncInbox()
                        updateHero()
                        if (dialog?.requiresUpdater() == true && visible.none { it == dialog }) close()
                    }
                }
            }
        }
        snapshotFlow { InboxStore.version }.collect { onInboxChanged() }
    }

    internal fun onInboxChanged() = commit {
        if (BulletinFeed.absorbInboxClears(store, applicable(), includeForced = true)) updateHero()
    }

    private fun present(item: Bulletin) {
        dialog = item
        show.value = true
    }

    private fun requestUpdate(item: Bulletin) {
        val policy = updates
        if (policy == null) openUpdate?.invoke(item.url)
        else if (policy.isCurrent()) scope.launch {
            val accepted = policy.openBulletin(store, item.id)
            if (!accepted && policy.isCurrent()) {
                items = runCatching { store.peekCached() }.getOrDefault(items)
                updateHero()
                showBriefMessage(DataStrings.current.mobileBulletinsCouldNotOpenUpdateChannel)
            }
        }
    }

    fun onHeroTap(item: Bulletin) {
        if (updates?.isCurrent() == false) return
        when {
            item.isPoll -> present(item)
            item.requiresUpdater() -> requestUpdate(item)
            else -> item.url?.takeIf { it.isNotBlank() && (updates == null || !it.isAndroidPackageLink()) }?.let(openUrl)
        }
    }

    fun dismiss(item: Bulletin) = commit {
        InboxStore.markRead(listOf(item.inboxId))
        if (!BulletinFeed.dismiss(store, item)) {
            if (updates != null) store.dismiss(item.id) else dismissUpdate(item.id)
        }
        updateHero()
    }

    private fun close() {
        show.value = false
        dialog = null
    }

    internal fun dismissDialog(item: Bulletin) {
        BulletinFeed.dismissDialog(store, item)
        updateHero()
        close()
    }

    internal fun confirmDialog(item: Bulletin) {
        close()
        if (item.level == BulletinLevel.FORCE_UPDATE) requestUpdate(item)
        else commit {
            InboxStore.markRead(listOf(item.inboxId))
            BulletinFeed.confirmDialog(store, item)
            updateHero()
        }
    }

    internal fun submitPoll(item: Bulletin, selected: List<String>) {
        scope.launch {
            val message = try {
                vote(item.id, selected)
                DataStrings.current.pollVoted
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                DataStrings.current.pollVoteFailed
            }
            showBriefMessage(message)
        }
        store.recordVote(item.id, selected)
        updateHero()
        close()
    }

    @Composable
    fun Dialog() {
        val shown = dialog ?: return
        BulletinLaunchDialog(shown, show, { dismissDialog(shown) }, { confirmDialog(shown) },
            onSubmitPoll = { submitPoll(shown, it) })
    }
}

/** 点击时历史列表或另一窗口可能已撤回公告，不使用路由里保存的安装目标。 */
internal suspend fun MobileUpdates.openBulletin(store: BulletinStore, id: String): Boolean {
    if (!isCurrent()) return false
    val item = synthetic()?.takeIf { it.id == id }
        ?: runCatching { store.peekCached().firstOrNull { it.id == id } }.getOrNull()
        ?: return false
    return open(item)
}

internal fun Bulletin.forMobileDetail(
    version: String, code: Int, hasUpdater: Boolean, updates: MobileUpdates? = null,
): Bulletin? {
    if (updates != null) return updates.applicable(this)?.takeUnless { it.isPoll }
    if (hasUpdater) return this
    if (!BulletinRules.isActive(this, Clock.System.now(), version, code)) return null
    return BulletinRules.resolveForVersion(this, version).takeUnless { it.requiresUpdater() || it.isPoll }
}

// Saved routes carry display text and a URL but omit version gates and expiry.
// Recheck a matching feed record before trusting a restored snapshot on a host without an updater.
internal fun initialBulletinDetail(
    notice: AppRoute.NoticeDetail, version: String, code: Int, hasUpdater: Boolean,
    updates: MobileUpdates? = null,
    archived: () -> List<Bulletin> = { emptyList() },
    withdrawn: () -> Boolean = { false },
    cached: () -> List<Bulletin>,
): AppRoute.NoticeDetail {
    val empty = AppRoute.NoticeDetail(notice.noticeId)
    if (updates?.isCurrent() == false || withdrawn()) return empty
    val inline = notice.title.isNotBlank() || notice.body.isNotBlank()
    val legacyUpdater = hasUpdater && updates == null
    if (legacyUpdater && inline) return notice
    val item = updates?.synthetic()?.takeIf { it.id == notice.noticeId }
        ?: cached().firstOrNull { it.id == notice.noticeId }
    if (inline) {
        val saved = archived().firstOrNull { it.id == notice.noticeId }
        val allowed = if (updates != null) saved?.let { updates.historical(it, item) }
            else saved?.takeUnless { it.requiresUpdater() || !it.forceBelow.isNullOrBlank() }
        if (allowed != null && AppRoute.NoticeDetail.of(allowed) == notice) return notice
    }
    if (item != null) {
        val allowed = item.forMobileDetail(version, code, hasUpdater, updates)
        return if (allowed != null) AppRoute.NoticeDetail.of(allowed) else AppRoute.NoticeDetail(notice.noticeId)
    }
    if (!legacyUpdater && BulletinLevel.parse(notice.level).requiresUpdater()) return empty
    if (updates != null && notice.url.isAndroidPackageLink()) {
        return notice.copy(url = "")
    }
    return notice
}

/** 详情先于启动同步打开时，等对应的消息入库。阅读不改变首页关闭或重要公告确认状态。 */
internal class BulletinRead {
    private val epoch = AccountContext.switchEpoch
    private val owner = AccountContext.activeAccountId

    private fun current() = epoch == AccountContext.switchEpoch && owner == AccountContext.activeAccountId

    fun markWhenPresent(id: String): Boolean {
        if (!current()) return true
        val inboxId = bulletinInboxId(id)
        val data = InboxStore.load(owner)
        if (inboxId in data.readAt) return true
        if (data.messages.none { it.id == inboxId && it.category == InboxCategories.BULLETIN }) return false
        if (current()) InboxStore.markRead(listOf(inboxId), owner)
        return true
    }

    suspend fun observe(id: String) {
        try {
            snapshotFlow { InboxStore.version }.first { markWhenPresent(id) }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            // 收纳暂时不可写时，公告仍可阅读。重新进入详情时重试。
        }
    }
}

internal suspend fun resolveMobileBulletin(
    id: String, version: String, code: Int, hasUpdater: Boolean, store: BulletinStore,
    updates: MobileUpdates? = null,
    retryUpdate: Boolean = false,
    fetch: suspend (String) -> BulletinApi.FetchResult? = BulletinApi::fetch,
): Bulletin? {
    suspend fun retryChannel(policy: MobileUpdates) {
        if (retryUpdate && policy.status.value == MobileUpdateStatus.Failed) policy.check()
        if (policy.isCurrent() && policy.status.value == MobileUpdateStatus.Failed) throw BulletinUpdateCheckFailed()
    }
    updates?.check(onlyIfUnchecked = true)
    if (updates?.isCurrent() == false) return null
    if (updates != null && updates.failedSynthetic(id)) {
        retryChannel(updates)
        return updates.synthetic()?.takeIf { it.id == id }
    }
    updates?.synthetic()?.takeIf { it.id == id }?.let { return it }
    val result = store.refreshFeed(version, code, commit = { write ->
        if (updates?.isCurrent() != false) write()
    }) { fetch(version)?.rawJson }
    currentCoroutineContext().ensureActive()
    if (updates?.isCurrent() == false || store.isWithdrawn(id)) return null
    val items = result?.items ?: store.cachedJson?.let(BulletinRules::parseFeedOrNull)?.let { store.peekCached() }
        ?: error(DataStrings.current.mobileBulletinsAnnouncementsTemporarilyUnavailable)
    val item = items.firstOrNull { it.id == id } ?: return null
    if (updates != null && updates.status.value == MobileUpdateStatus.Failed && !item.isPoll &&
        BulletinRules.isActive(item, Clock.System.now(), version, code) &&
        BulletinRules.resolveForVersion(item, version).requiresUpdater()
    ) {
        retryChannel(updates)
        if (!updates.isCurrent()) return null
        // Re-read the committed feed after the suspension: another window may have withdrawn the notice.
        return store.peekCached().firstOrNull { it.id == id }?.forMobileDetail(version, code, hasUpdater, updates)
    }
    return item.forMobileDetail(version, code, hasUpdater, updates)
}

/** A cold deep link may arrive before the launch fetch. Apply targeting to both disk and network. */
@Composable
fun MobileBulletinDetail(
    notice: AppRoute.NoticeDetail, version: String, code: Int, hasUpdater: Boolean = false,
    onBack: () -> Unit, onOpenUrl: (String) -> Unit,
    updates: MobileUpdates? = null,
) {
    val store = remember { BulletinStore() }
    val scope = rememberCoroutineScope()
    val status = updates?.status?.collectAsState()?.value
    LaunchedEffect(updates) { updates?.check(onlyIfUnchecked = true) }
    val initial = remember(notice, version, code, hasUpdater, updates, status) {
        initialBulletinDetail(notice, version, code, hasUpdater, updates,
            archived = { runCatching { store.peekArchived(hasUpdater || updates != null) }.getOrDefault(emptyList()) },
            withdrawn = { runCatching { store.isWithdrawn(notice.noticeId) }.getOrDefault(false) },
        ) {
            runCatching { store.peekCached() }.getOrDefault(emptyList())
        }
    }
    val read = remember(notice, updates) { BulletinRead() }
    key(updates, status) {
        NoticeDetailScreen(
            notice = initial, onBack = onBack, onOpenUrl = onOpenUrl,
            cachedBulletin = { null }, // already checked above, including inline routes
            onRead = read::observe,
            resolveBulletin = { id, retryUpdate ->
                resolveMobileBulletin(id, version, code, hasUpdater, store, updates, retryUpdate)
            },
            onUpdate = updates?.let { policy ->
                {
                    scope.launch {
                        if (!policy.openBulletin(store, notice.noticeId) && policy.isCurrent()) {
                            showBriefMessage(DataStrings.current.mobileBulletinsCouldNotOpenUpdateChannel)
                        }
                    }
                    Unit
                }
            },
        )
    }
}
