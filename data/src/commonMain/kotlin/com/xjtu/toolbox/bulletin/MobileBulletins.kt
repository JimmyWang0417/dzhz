package com.xjtu.toolbox.bulletin

import androidx.compose.runtime.*
import com.xjtu.toolbox.feedback.FeedbackApi
import com.xjtu.toolbox.feedback.FeedbackStore
import com.xjtu.toolbox.inbox.InboxCategories
import com.xjtu.toolbox.inbox.InboxStore
import com.xjtu.toolbox.inbox.OwnInbox
import com.xjtu.toolbox.nav.AppRoute
import com.xjtu.toolbox.platform.showBriefMessage
import kotlinx.coroutines.*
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
) {
    private val store = BulletinStore()
    private var items = emptyList<Bulletin>()
    var visible by mutableStateOf<List<Bulletin>>(emptyList())
        private set
    private var dialog by mutableStateOf<Bulletin?>(null)
    private val show = mutableStateOf(false)
    val showing get() = show.value && dialog != null

    suspend fun refresh() {
        items = runCatching { store.peekCached() }.getOrDefault(emptyList())
        updateHero()
        val result = try {
            fetch(version)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            null
        }
        currentCoroutineContext().ensureActive()
        // A cache miss while offline is not an authoritative empty feed.
        if (result == null && items.isEmpty()) return
        commit {
            if (result != null) {
                items = result.items
                runCatching { store.cachedJson = result.rawJson }
            }
            val active = applicable().filterNot { it.isPoll }
            InboxStore.replace(InboxCategories.BULLETIN, active.map(OwnInbox::bulletin))
            BulletinFeed.restoreForcedInInbox(active)
            BulletinFeed.absorbInboxClears(store, active, includeForced = false)
            val seen = store.dismissedIds + store.ackedIds
            InboxStore.markRead(active.filter { it.id in seen }.map { it.inboxId })
        }
    }

    /** Android checks for app updates between refreshing the feed and picking a single dialog. */
    fun finishLaunch() {
        updateHero()
        BulletinRules.pickLaunchDialog(visible)?.let(::present)
    }

    private fun applicable(): List<Bulletin> {
        val now = Clock.System.now()
        return items.filter { BulletinRules.isActive(it, now, version, code) }
            .map { BulletinRules.resolveForVersion(it, version) }
            .filter { openUpdate != null || !it.requiresUpdater() }
    }

    fun updateHero() {
        visible = BulletinFeed.visible(store, applicable(), listOfNotNull(synthetic()), version, code)
    }

    suspend fun observeInbox() {
        snapshotFlow { InboxStore.version }.collect { onInboxChanged() }
    }

    internal fun onInboxChanged() = commit {
        if (BulletinFeed.absorbInboxClears(store, applicable(), includeForced = true)) updateHero()
    }

    private fun present(item: Bulletin) {
        dialog = item
        show.value = true
    }

    fun onHeroTap(item: Bulletin) {
        when {
            item.isPoll -> present(item)
            item.requiresUpdater() -> openUpdate?.invoke(item.url)
            else -> item.url?.takeIf { it.isNotBlank() }?.let(openUrl)
        }
    }

    fun dismiss(item: Bulletin) = commit {
        InboxStore.markRead(listOf(item.inboxId))
        if (!BulletinFeed.dismiss(store, item)) dismissUpdate(item.id)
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
        if (item.level == BulletinLevel.FORCE_UPDATE) openUpdate?.invoke(item.url)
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
                "已投票，感谢参与"
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                "投票没发出去，可到反馈页改投"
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

private fun Bulletin.requiresUpdater() =
    synthesized || level == BulletinLevel.UPDATE || level == BulletinLevel.FORCE_UPDATE

/** A cold deep link may arrive before the launch fetch. Apply targeting to both disk and network. */
@Composable
fun MobileBulletinDetail(
    notice: AppRoute.NoticeDetail, version: String, code: Int, hasUpdater: Boolean,
    onBack: () -> Unit, onOpenUrl: (String) -> Unit,
) {
    val store = remember { BulletinStore() }
    fun find(items: List<Bulletin>, id: String): Bulletin? {
        val item = items.firstOrNull { it.id == id } ?: return null
        if (hasUpdater) return item
        if (!BulletinRules.isActive(item, Clock.System.now(), version, code)) return null
        return BulletinRules.resolveForVersion(item, version).takeUnless { it.requiresUpdater() || it.isPoll }
    }
    NoticeDetailScreen(
        notice = notice, onBack = onBack, onOpenUrl = onOpenUrl,
        cachedBulletin = { find(store.peekCached(), it) },
        resolveBulletin = { id ->
            BulletinApi.fetch(version)?.let { result ->
                runCatching { store.cachedJson = result.rawJson }
                find(result.items, id)
            }
        },
    )
}
