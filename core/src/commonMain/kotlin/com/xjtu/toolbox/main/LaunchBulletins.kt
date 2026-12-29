package com.xjtu.toolbox.main

import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.xjtu.toolbox.bulletin.Bulletin
import com.xjtu.toolbox.bulletin.BulletinFeed
import com.xjtu.toolbox.bulletin.BulletinLaunchDialog
import com.xjtu.toolbox.bulletin.BulletinLevel
import com.xjtu.toolbox.bulletin.BulletinRules
import com.xjtu.toolbox.bulletin.BulletinStore
import com.xjtu.toolbox.bulletin.inboxId
import com.xjtu.toolbox.core.l10n.CoreStrings
import com.xjtu.toolbox.inbox.InboxCategories
import com.xjtu.toolbox.inbox.InboxStore
import com.xjtu.toolbox.inbox.OwnInbox
import com.xjtu.toolbox.platform.showBriefMessage
import com.xjtu.toolbox.platform.showFailure
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import kotlin.time.Clock

/** 公告和应用更新交界的那几件事，由各端给。 */
interface LaunchUpdateHost {
    /** 查到的新版本，拼成首页公告条里的一条；没有新版本、或用户已经关掉它时为 null。 */
    fun heroNotice(): Bulletin?

    /** 用户在首页关掉了 [heroNotice] 那一条。 */
    fun dismissHeroNotice(id: String)

    /** 点了更新类公告（强制升级、新版本）：去更新，拿不到安装包时退到公告自带的 [fallbackUrl]。 */
    fun openUpdate(fallbackUrl: String?)
}

/** 启动时的公告：首页堆叠条、最重要的一条弹框、投票，以及和消息收纳的对账。 */
@Stable
class LaunchBulletins(
    private val versionName: String,
    private val versionCode: Int,
    private val scope: CoroutineScope,
    private val updates: LaunchUpdateHost,
    /** 从服务端取公告原文；取不到返回 null。 */
    private val fetch: suspend () -> String?,
    /** 提交投票；失败抛异常。 */
    private val vote: suspend (pollId: String, selected: List<String>) -> Unit,
    private val openUrl: (String) -> Unit,
) {
    private val store = BulletinStore()

    /** 首页顶部的公告堆叠条。 */
    var hero by mutableStateOf<List<Bulletin>>(emptyList())
        private set

    /** 正在弹框的那一条公告；null = 不弹。 */
    val dialog: Bulletin? get() = dialogBulletin.takeIf { showDialog.value }

    private var dialogBulletin by mutableStateOf<Bulletin?>(null)
    private val showDialog = mutableStateOf(false)

    /** 先用上次存下来的铺一遍，没网也看得到。 */
    fun showCached() = applyHero(store.peekCached())

    /** 取一次最新的并和收纳对账，返回这次该用的那份（取不到就是上次存下来的）。首页公告条还没换，见 [present]。 */
    suspend fun refresh(): List<Bulletin> {
        val fetched = try {
            store.refreshFeed(versionName, versionCode) { fetch() }
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            null
        }
        val items = fetched?.items ?: store.peekCached()
        syncInbox(items)
        return items
    }

    /** 查完更新以后换上首页公告条，并挑出要弹框的那一条；有就弹并返回 true。 */
    fun present(items: List<Bulletin>): Boolean {
        applyHero(items)
        show(BulletinRules.pickLaunchDialog(hero) ?: return false)
        return true
    }

    fun onHeroTap(bulletin: Bulletin) {
        val url = bulletin.url
        when {
            bulletin.isPoll -> show(bulletin)
            bulletin.level == BulletinLevel.FORCE_UPDATE ||
                bulletin.level == BulletinLevel.UPDATE ||
                bulletin.synthesized -> updates.openUpdate(url)
            !url.isNullOrBlank() -> openUrl(url)
        }
    }

    fun dismissHero(bulletin: Bulletin) {
        InboxStore.markRead(listOf(OwnInbox.bulletin(bulletin).id))
        if (!BulletinFeed.dismiss(store, bulletin)) updates.dismissHeroNotice(bulletin.id)
        refreshHero()
    }

    /** 记账有变动（关掉了某条、更新提示已读）之后，按现在的账重算首页公告条。 */
    fun refreshHero() = applyHero(store.peekCached())

    /** 收纳有变动（可能刚清除了公告）：同步记账，首页公告条跟着更新。 */
    fun onInboxChanged() {
        val active = activeForInbox(store.peekCached())
        if (BulletinFeed.absorbInboxClears(store, active, includeForced = true)) refreshHero()
    }

    /** 账号创建或切换后，用已缓存的公告列表对当前账号的消息收纳重新对账并刷新首页公告条，不重发网络请求也不重复弹框。 */
    fun reconcileInboxForAccount() {
        val cached = store.peekCached()
        syncInbox(cached)
        applyHero(cached)
    }

    @Composable
    fun Dialog() {
        val shown = dialog ?: return
        BulletinLaunchDialog(
            bulletin = shown,
            show = showDialog,
            onDismiss = { dismissDialog(shown) },
            onPrimary = { confirmDialog(shown) },
            onSubmitPoll = { submitPoll(shown, it) },
        )
    }

    private fun dismissDialog(bulletin: Bulletin) {
        // 只有「必须升级」那一条要记账（推迟到下次冷启动），判据在 `:feature:home` 的 `BulletinFeed`
        if (bulletin.level == BulletinLevel.FORCE_UPDATE) {
            BulletinFeed.dismissDialog(store, bulletin)
            refreshHero()
        }
        closeDialog()
    }

    private fun confirmDialog(bulletin: Bulletin) {
        closeDialog()
        if (bulletin.level == BulletinLevel.FORCE_UPDATE) {
            updates.openUpdate(bulletin.url)
        } else {
            InboxStore.markRead(listOf(OwnInbox.bulletin(bulletin).id))
            BulletinFeed.confirmDialog(store, bulletin)
            refreshHero()
        }
    }

    /** 投票：本地先标记已答免得反复重弹，提交结果用短提示告知。 */
    private fun submitPoll(bulletin: Bulletin, selected: List<String>) {
        scope.launch {
            val ok = runCatching { vote(bulletin.id, selected) }.isSuccess
            val strings = CoreStrings.current
            if (ok) showBriefMessage(strings.pollVotedToast) else showFailure(strings.pollVoteFailed)
        }
        store.recordVote(bulletin.id, selected)
        refreshHero()
        closeDialog()
    }

    private fun show(bulletin: Bulletin) {
        dialogBulletin = bulletin
        showDialog.value = true
    }

    private fun closeDialog() {
        showDialog.value = false
        dialogBulletin = null
    }

    /**
     * 收纳里的「工具箱公告」：当前版本、当前时间有效的全部公告，投票留给首页和弹框处理。
     * 三处对账：首页关过的算已读；收纳里清除过的按首页 ✕ 记账（首页、弹窗不再出现）；
     * 「必须升级」划掉也只推迟，冷启动放回收纳。
     */
    private fun syncInbox(remote: List<Bulletin>) {
        val active = activeForInbox(remote)
        InboxStore.replace(InboxCategories.BULLETIN, active.map(OwnInbox::bulletin))
        BulletinFeed.restoreForcedInInbox(active)
        BulletinFeed.absorbInboxClears(store, active, includeForced = false)
        val seen = store.dismissedIds + store.ackedIds
        InboxStore.markRead(active.filter { it.id in seen }.map { it.inboxId })
    }

    private fun activeForInbox(remote: List<Bulletin>): List<Bulletin> {
        val now = Clock.System.now()
        return remote
            .filter { !it.isPoll && BulletinRules.isActive(it, now, versionName, versionCode) }
            .map { BulletinRules.resolveForVersion(it, versionName) }
    }

    private fun applyHero(remote: List<Bulletin>) {
        hero = BulletinFeed.visible(
            store = store,
            cached = remote,
            extras = listOfNotNull(updates.heroNotice()),
            currentVersion = versionName,
            currentVersionCode = versionCode,
        )
    }
}
