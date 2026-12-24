package com.xjtu.toolbox.main

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.util.Log
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.platform.LocalContext
import com.xjtu.toolbox.BuildConfig
import com.xjtu.toolbox.bulletin.Bulletin
import com.xjtu.toolbox.bulletin.BulletinApi
import com.xjtu.toolbox.bulletin.BulletinFeed
import com.xjtu.toolbox.bulletin.BulletinLaunchDialog
import com.xjtu.toolbox.bulletin.BulletinLevel
import com.xjtu.toolbox.bulletin.BulletinRules
import com.xjtu.toolbox.bulletin.BulletinStore
import com.xjtu.toolbox.bulletin.inboxId
import com.xjtu.toolbox.data.CredentialStore
import com.xjtu.toolbox.feedback.FeedbackApi
import com.xjtu.toolbox.feedback.FeedbackStore
import com.xjtu.toolbox.inbox.InboxCategories
import com.xjtu.toolbox.inbox.InboxStore
import com.xjtu.toolbox.inbox.OwnInbox
import com.xjtu.toolbox.update.AppChangelog
import com.xjtu.toolbox.update.AppUpdateInfo
import com.xjtu.toolbox.update.AppUpdater
import com.xjtu.toolbox.update.AutoUpdateDialog
import com.xjtu.toolbox.prwatch.PrState
import com.xjtu.toolbox.prwatch.PrWatchStore
import com.xjtu.toolbox.update.PrBuild
import com.xjtu.toolbox.update.UpdateNoticeDialog
import com.xjtu.toolbox.update.UpdateTrack
import com.xjtu.toolbox.shell.ShellLaunchLayer
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import kotlin.time.Clock

/** 启动时的公告（首页堆叠条 + 最重要的一条弹框）、自动检查到的新版本、本地更新日志。 */
@Stable
class LaunchNotices(
    private val context: Context,
    private val credentialStore: CredentialStore,
    private val scope: CoroutineScope,
) {
    private val bulletinStore = BulletinStore()

    /** 上一次运行的版本；全新安装为 null。 */
    val previousRunVersion: String? = credentialStore.lastRunVersion

    /** 自上次已见之后的全部新版本更新日志，堆叠展示。 */
    val pendingChangelog = AppChangelog.since(credentialStore.lastSeenChangelogVersion ?: previousRunVersion)

    /** 全新安装不弹更新日志。 */
    val showChangelog = mutableStateOf(pendingChangelog.isNotEmpty() && previousRunVersion != null)

    /** 首页顶部的公告堆叠条。 */
    var heroBulletins by mutableStateOf<List<Bulletin>>(emptyList())
        private set

    /** 启动时弹框的那一条公告。 */
    var launchDialogBulletin by mutableStateOf<Bulletin?>(null)
        private set
    val showBulletinDialog = mutableStateOf(false)

    /** 正在弹框展示的新版本；null = 不弹。 */
    var autoUpdate by mutableStateOf<AppUpdateInfo?>(null)
        private set

    /** 公告与更新都查完了，才轮到本地更新日志弹框（同一时刻只弹一层）。 */
    var checkFinished by mutableStateOf(false)
        private set

    private var pendingUpdate: AppUpdateInfo? = null

    suspend fun check() {
        if (credentialStore.lastRunVersion != BuildConfig.VERSION_NAME) {
            credentialStore.lastRunVersion = BuildConfig.VERSION_NAME
        }
        // #926：开发版搬去独立应用后，同包名的旧开发版收到过渡版，在这里切回测试版并提示一次
        if (credentialStore.migrateLegacyDevTrack()) {
            com.xjtu.toolbox.platform.showBriefMessage("开发版已改为独立应用「岱宗盒子 Dev」，本应用已切回测试版；可在 设置 → 更新 里安装开发版")
        }
        applyHero(bulletinStore.peekCached(), null)

        val fetched = runCatching {
            bulletinStore.refreshFeed(BuildConfig.VERSION_NAME, BuildConfig.VERSION_CODE) {
                BulletinApi.fetch(BuildConfig.VERSION_NAME)?.rawJson
            }
        }.getOrNull()
        val remoteItems = fetched?.items ?: bulletinStore.peekCached()
        syncInbox(remoteItems)

        var update: AppUpdateInfo? = null
        if (shouldAutoCheckUpdate(PrBuild.current != null, credentialStore.lastAutoUpdateCheckAt, System.currentTimeMillis())) {
            try {
                update = AppUpdater.check(
                    channel = credentialStore.updateChannel,
                    track = credentialStore.updateTrack,
                )
                credentialStore.lastAutoUpdateCheckAt = System.currentTimeMillis()
            } catch (e: Exception) {
                Log.w("AppUpdater", "startup update check failed", e)
            }
        }
        if (update != null) pendingUpdate = update
        applyHero(remoteItems, update)
        val picked = BulletinRules.pickLaunchDialog(heroBulletins)
        if (picked != null) {
            launchDialogBulletin = picked
            showBulletinDialog.value = true
        } else if (update != null && (update.prNumber > 0 || !credentialStore.isUpdateNoticeSeen(autoSeenKey(update)))) {
            // PR 测试包推迟后下次启动仍提示：测试时需要尽快换到最新构建
            autoUpdate = update
        } else if (BuildConfig.IS_DEV_APP) {
            autoUpdate = trackedPrUpdate()
        }
        checkFinished = true
    }

    /** Dev 应用正在追踪的 PR 有没有新包；同一个包只提示一次。PR 合并或关闭后说一声，不再追踪。 */
    private suspend fun trackedPrUpdate(): AppUpdateInfo? {
        val store = PrWatchStore()
        val number = store.tracked.takeIf { it > 0 } ?: return null
        return try {
            val found = PrBuild.lookup(number, PrBuild.installed(context))
            // 查的这会儿用户可能已经换了追踪对象
            if (store.tracked != number) return null
            if (found.state != PrState.OPEN) {
                store.tracked = 0
                val outcome = if (found.state == PrState.MERGED) "已合并，更新开发版就能用到" else "已关闭"
                com.xjtu.toolbox.platform.showBriefMessage("PR #$number $outcome，不再追踪")
                null
            } else {
                found.update?.takeUnless { credentialStore.isUpdateNoticeSeen(autoSeenKey(it)) }
            }
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.w("AppUpdater", "tracked PR check failed", e)
            null
        }
    }

    fun onHeroTap(bulletin: Bulletin) {
        val url = bulletin.url
        when {
            bulletin.isPoll -> {
                launchDialogBulletin = bulletin
                showBulletinDialog.value = true
            }
            bulletin.level == BulletinLevel.FORCE_UPDATE ||
                bulletin.level == BulletinLevel.UPDATE ||
                bulletin.synthesized -> openPendingUpdate(url)
            !url.isNullOrBlank() -> openUrl(url)
        }
    }

    fun dismissHero(bulletin: Bulletin) {
        InboxStore.markRead(listOf(OwnInbox.bulletin(bulletin).id))
        if (!BulletinFeed.dismiss(bulletinStore, bulletin)) {
            credentialStore.markUpdateNoticeSeen(bulletin.id)
        }
        refreshHero()
    }

    internal fun dismissBulletinDialog(bulletin: Bulletin) {
        // 只有「必须升级」那一条要记账（推迟到下次冷启动），判据在 `:feature:home` 的 `BulletinFeed`
        if (bulletin.level == BulletinLevel.FORCE_UPDATE) {
            BulletinFeed.dismissDialog(bulletinStore, bulletin)
            refreshHero()
        }
        closeBulletinDialog()
    }

    internal fun confirmBulletinDialog(bulletin: Bulletin) {
        closeBulletinDialog()
        if (bulletin.level == BulletinLevel.FORCE_UPDATE) {
            openPendingUpdate(bulletin.url)
        } else {
            InboxStore.markRead(listOf(OwnInbox.bulletin(bulletin).id))
            BulletinFeed.confirmDialog(bulletinStore, bulletin)
            refreshHero()
        }
    }

    /** 投票：本地先标记已答免得反复重弹，提交结果用短提示告知。 */
    internal fun submitPoll(bulletin: Bulletin, selected: List<String>) {
        scope.launch {
            val ok = runCatching {
                FeedbackApi.vote(
                    pollId = bulletin.id,
                    selected = selected,
                    anonId = FeedbackStore.anonId(),
                )
            }.isSuccess
            val message = if (ok) "已投票，感谢参与" else "投票没发出去，可到反馈页改投"
            com.xjtu.toolbox.platform.showBriefMessage(message)
        }
        bulletinStore.recordVote(bulletin.id, selected)
        refreshHero()
        closeBulletinDialog()
    }

    internal fun dismissAutoUpdate() {
        autoUpdate?.let { credentialStore.markUpdateNoticeSeen(autoSeenKey(it)) }
        autoUpdate = null
        refreshHero()
    }

    internal fun dismissChangelog() {
        credentialStore.lastSeenChangelogVersion = BuildConfig.VERSION_NAME
        showChangelog.value = false
    }

    private fun closeBulletinDialog() {
        showBulletinDialog.value = false
        launchDialogBulletin = null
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
        BulletinFeed.absorbInboxClears(bulletinStore, active, includeForced = false)
        val seen = bulletinStore.dismissedIds + bulletinStore.ackedIds
        InboxStore.markRead(active.filter { it.id in seen }.map { it.inboxId })
    }

    private fun activeForInbox(remote: List<Bulletin>): List<Bulletin> {
        val now = Clock.System.now()
        return remote
            .filter { !it.isPoll && BulletinRules.isActive(it, now, BuildConfig.VERSION_NAME, BuildConfig.VERSION_CODE) }
            .map { BulletinRules.resolveForVersion(it, BuildConfig.VERSION_NAME) }
    }

    /** 收纳有变动（可能刚清除了公告）：同步记账，首页公告条跟着更新。 */
    internal fun onInboxChanged() {
        val active = activeForInbox(bulletinStore.peekCached())
        if (BulletinFeed.absorbInboxClears(bulletinStore, active, includeForced = true)) refreshHero()
    }

    private fun refreshHero() = applyHero(bulletinStore.peekCached(), pendingUpdate)

    private fun applyHero(remote: List<Bulletin>, update: AppUpdateInfo?) {
        val synthetic = update?.let { info ->
            BulletinRules.syntheticUpdate(info.version, info.channel)
                .let { if (info.prNumber > 0) it.copy(title = "发现新构建 ${info.version}") else it }
                .takeUnless { credentialStore.isUpdateNoticeSeen(it.id) }
        }
        heroBulletins = BulletinFeed.visible(
            store = bulletinStore,
            cached = remote,
            extras = listOfNotNull(synthetic),
            currentVersion = BuildConfig.VERSION_NAME,
            currentVersionCode = BuildConfig.VERSION_CODE,
        )
    }

    /**
     * 强制更新是公告指定要升到正式版，不能把开了预览开关的人引到预览版上。
     * Dev 应用例外：正式版是主应用的包，装上是另一个应用、修不了它自己，只能取开发版（#926）。
     * PR 测试包同理，只能取本 PR 的最新构建。
     */
    private fun openPendingUpdate(fallbackUrl: String?) {
        pendingUpdate?.let {
            autoUpdate = it
            return
        }
        val track = if (BuildConfig.IS_DEV_APP) UpdateTrack.DEV else UpdateTrack.STABLE
        scope.launch {
            runCatching {
                when (val pr = PrBuild.current) {
                    null -> AppUpdater.fetchLatest(credentialStore.updateChannel, track)
                    else -> PrBuild.lookup(pr.number, pr).update ?: error("还没有比这个更新的包")
                }
            }
                .onSuccess { update ->
                    pendingUpdate = update
                    autoUpdate = update
                }
                .onFailure {
                    val page = fallbackUrl ?: AppUpdater.releasesPageUrl()
                    if (!openUrl(page)) {
                        com.xjtu.toolbox.platform.showBriefMessage(com.xjtu.toolbox.error.FriendlyError.of(it, "检查更新"))
                    }
                }
        }
    }

    private fun openUrl(url: String): Boolean = runCatching {
        context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    }.isSuccess

    private fun autoSeenKey(update: AppUpdateInfo) = "auto_${update.channel}_${update.version}"
}

/** 启动时要不要查更新：平时每天一次，PR 测试包每次都查（#1128）。 */
internal fun shouldAutoCheckUpdate(isPrBuild: Boolean, lastCheckAt: Long, now: Long): Boolean =
    isPrBuild || now - lastCheckAt >= AppUpdater.AUTO_CHECK_INTERVAL_MS

@Composable
fun rememberLaunchNotices(credentialStore: CredentialStore): LaunchNotices {
    val context = LocalContext.current.applicationContext
    val scope = rememberCoroutineScope()
    val notices = remember { LaunchNotices(context, credentialStore, scope) }
    LaunchedEffect(notices) {
        notices.check()
        // 冷启动对完账之后才开始跟：收纳里清除一条公告，首页公告条立刻撤下
        snapshotFlow { InboxStore.version }.collect { notices.onInboxChanged() }
    }
    return notices
}

/** 启动弹框，同一刻只弹优先级最高的一个（WindowBottomSheet 叠两层会互相顶掉）。 */
@Composable
fun LaunchNoticeDialogs(notices: LaunchNotices) {
    val bulletin = notices.launchDialogBulletin
    val update = notices.autoUpdate
    when (ShellLaunchLayer.layer(
        bulletin = notices.showBulletinDialog.value && bulletin != null,
        update = update != null,
        changelog = notices.checkFinished && notices.showChangelog.value,
    )) {
        ShellLaunchLayer.BULLETIN -> bulletin?.let { shown ->
            BulletinLaunchDialog(
                bulletin = shown,
                show = notices.showBulletinDialog,
                onDismiss = { notices.dismissBulletinDialog(shown) },
                onPrimary = { notices.confirmBulletinDialog(shown) },
                onSubmitPoll = { notices.submitPoll(shown, it) },
            )
        }
        ShellLaunchLayer.UPDATE -> update?.let { pending ->
            AutoUpdateDialog(pending, onDismiss = notices::dismissAutoUpdate)
        }
        ShellLaunchLayer.CHANGELOG -> UpdateNoticeDialog(
            entries = notices.pendingChangelog,
            show = notices.showChangelog,
            fromVersion = notices.previousRunVersion?.takeIf { it != BuildConfig.VERSION_NAME },
            onDismiss = notices::dismissChangelog,
        )
        null -> Unit
    }
}
