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
import com.xjtu.toolbox.bulletin.BulletinRules
import com.xjtu.toolbox.data.CredentialStore
import com.xjtu.toolbox.feedback.FeedbackApi
import com.xjtu.toolbox.feedback.FeedbackStore
import com.xjtu.toolbox.inbox.InboxStore
import com.xjtu.toolbox.update.AppChangelog
import com.xjtu.toolbox.update.AppUpdateInfo
import com.xjtu.toolbox.update.AppUpdater
import com.xjtu.toolbox.update.AutoUpdateDialog
import com.xjtu.toolbox.prwatch.PrState
import com.xjtu.toolbox.prwatch.PrWatchStore
import com.xjtu.toolbox.update.PrBuild
import com.xjtu.toolbox.update.UpdateDownloads
import com.xjtu.toolbox.update.UpdateNoticeDialog
import com.xjtu.toolbox.update.UpdateTrack
import com.xjtu.toolbox.shell.ShellLaunchLayer
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import com.xjtu.toolbox.app.l10n.AppStrings

/** 启动时的公告（见 [LaunchBulletins]）、自动检查到的新版本、本地更新日志。 */
@Stable
class LaunchNotices(
    private val context: Context,
    private val credentialStore: CredentialStore,
    private val scope: CoroutineScope,
) : LaunchUpdateHost {
    /** 公告那一半在公共层；这里管更新和更新日志。 */
    internal val bulletins = LaunchBulletins(
        versionName = BuildConfig.VERSION_NAME,
        versionCode = BuildConfig.VERSION_CODE,
        scope = scope,
        updates = this,
        fetch = { BulletinApi.fetch(BuildConfig.VERSION_NAME)?.rawJson },
        vote = { pollId, selected -> FeedbackApi.vote(pollId = pollId, selected = selected, anonId = FeedbackStore.anonId()) },
        openUrl = { openUrl(it) },
        votesOf = { ids ->
            // 外层只等三秒，到点要能真的断开
            com.xjtu.toolbox.network.cancellingCalls { FeedbackApi.pollResults(ids, FeedbackStore.anonId()) }.mapNotNull { (id, poll) -> poll.mine?.let { id to it } }.toMap()
        },
    )

    /** 上一次运行的版本；全新安装为 null。 */
    val previousRunVersion: String? = credentialStore.lastRunVersion

    /** 自上次已见之后的全部新版本更新日志，堆叠展示。 */
    val pendingChangelog = AppChangelog.since(credentialStore.lastSeenChangelogVersion ?: previousRunVersion)

    /** 全新安装不弹更新日志。 */
    val showChangelog = mutableStateOf(pendingChangelog.isNotEmpty() && previousRunVersion != null)

    /** 正在弹框展示的新版本；null = 不弹。 */
    var autoUpdate by mutableStateOf<AppUpdateInfo?>(null)
        private set

    /** 公告与更新都查完了，才轮到本地更新日志弹框（同一时刻只弹一层）。 */
    var checkFinished by mutableStateOf(false)
        private set

    private var pendingUpdate: AppUpdateInfo? = null
    private var checkStarted = false
    private var bulletinPresented = false

    suspend fun checkOnce() = checkOnce(::check)

    internal suspend fun checkOnce(action: suspend () -> Unit) {
        if (checkStarted) return
        checkStarted = true
        try {
            action()
        } catch (e: CancellationException) {
            checkStarted = false
            throw e
        }
    }

    suspend fun check() {
        if (credentialStore.lastRunVersion != BuildConfig.VERSION_NAME) {
            credentialStore.lastRunVersion = BuildConfig.VERSION_NAME
        }
        // #926：开发版搬去独立应用后，同包名的旧开发版收到过渡版，在这里切回测试版并提示一次
        if (credentialStore.migrateLegacyDevTrack()) {
            com.xjtu.toolbox.platform.showBriefMessage(AppStrings.current.mainDevSplitNotice)
        }
        bulletins.showCached()
        val items = bulletins.refresh()

        var update: AppUpdateInfo? = null
        if (shouldAutoCheckUpdate(PrBuild.current != null, credentialStore.lastAutoUpdateCheckAt, System.currentTimeMillis())) {
            try {
                update = AppUpdater.check(
                    channel = credentialStore.updateChannel,
                    track = credentialStore.updateTrack,
                )
                credentialStore.lastAutoUpdateCheckAt = System.currentTimeMillis()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.w("AppUpdater", "startup update check failed", e)
            }
        }
        if (update != null) {
            pendingUpdate = update
            if (credentialStore.prefetchUpdateOnWifi) UpdateDownloads.prefetch(context, update)
        }
        if (presentBulletinsOnce(items)) {
            // 公告弹框优先，更新等下次
        } else if (update != null && (update.prNumber > 0 || !credentialStore.isUpdateNoticeSeen(autoSeenKey(update)))) {
            // PR 测试包推迟后下次启动仍提示：测试时需要尽快换到最新构建
            autoUpdate = update
        } else if (BuildConfig.IS_DEV_APP) {
            autoUpdate = trackedPrUpdate()
        }
        checkFinished = true
    }

    private fun presentBulletinsOnce(items: List<Bulletin>): Boolean {
        if (bulletinPresented || !bulletins.present(items)) return false
        bulletinPresented = true
        return true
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
                val outcome = if (found.state == PrState.MERGED) AppStrings.current.mainPrMerged else AppStrings.current.mainPrClosed
                com.xjtu.toolbox.platform.showBriefMessage(AppStrings.current.mainPrTrackingEnded(number, outcome))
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

    internal fun dismissAutoUpdate() {
        autoUpdate?.let { credentialStore.markUpdateNoticeSeen(autoSeenKey(it)) }
        autoUpdate = null
        bulletins.refreshHero()
    }

    internal fun dismissChangelog() {
        credentialStore.lastSeenChangelogVersion = BuildConfig.VERSION_NAME
        showChangelog.value = false
    }

    override fun heroNotice(): Bulletin? = pendingUpdate?.let { info ->
        BulletinRules.syntheticUpdate(info.version, info.channel)
            .let { if (info.prNumber > 0) it.copy(title = AppStrings.current.mainPrNewBuild(info.version)) else it }
            .takeUnless { credentialStore.isUpdateNoticeSeen(it.id) }
    }

    override fun dismissHeroNotice(id: String) = credentialStore.markUpdateNoticeSeen(id)

    /**
     * 强制更新是公告指定要升到正式版，不能把开了预览开关的人引到预览版上。
     * Dev 应用例外：正式版是主应用的包，装上是另一个应用、修不了它自己，只能取开发版（#926）。
     * PR 测试包同理，只能取本 PR 的最新构建。
     */
    override fun openUpdate(fallbackUrl: String?) {
        pendingUpdate?.let {
            autoUpdate = it
            return
        }
        val track = if (BuildConfig.IS_DEV_APP) UpdateTrack.DEV else UpdateTrack.STABLE
        scope.launch {
            runCatching {
                when (val pr = PrBuild.current) {
                    null -> AppUpdater.fetchLatest(credentialStore.updateChannel, track)
                    else -> PrBuild.lookup(pr.number, pr).update ?: error(AppStrings.current.mainPrNoNewerBuild)
                }
            }
                .onSuccess { update ->
                    pendingUpdate = update
                    autoUpdate = update
                }
                .onFailure {
                    val page = fallbackUrl ?: AppUpdater.releasesPageUrl()
                    if (!openUrl(page)) {
                        com.xjtu.toolbox.platform.showFailure(com.xjtu.toolbox.error.FriendlyError.of(it, AppStrings.current.mainCheckUpdateAction))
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
fun rememberLaunchNoticesState(credentialStore: CredentialStore): LaunchNotices {
    val context = LocalContext.current.applicationContext
    val scope = rememberCoroutineScope()
    return remember { LaunchNotices(context, credentialStore, scope) }
}

@Composable
fun LaunchNoticesEffect(notices: LaunchNotices, accountId: String? = null) {
    LaunchedEffect(notices) {
        notices.checkOnce()
        // 冷启动对完账之后才开始跟：收纳里清除一条公告，首页公告条立刻撤下
        snapshotFlow { InboxStore.version }.collect { notices.bulletins.onInboxChanged() }
    }
    LaunchedEffect(notices, accountId) {
        if (notices.checkFinished) notices.bulletins.reconcileInboxForAccount()
    }
}

@Composable
fun rememberLaunchNotices(credentialStore: CredentialStore): LaunchNotices =
    rememberLaunchNoticesState(credentialStore).also { LaunchNoticesEffect(it) }

/** 启动弹框，同一刻只弹优先级最高的一个（WindowBottomSheet 叠两层会互相顶掉）。 */
@Composable
fun LaunchNoticeDialogs(notices: LaunchNotices) {
    val update = notices.autoUpdate
    when (ShellLaunchLayer.layer(
        bulletin = notices.bulletins.dialog != null,
        update = update != null,
        changelog = notices.checkFinished && notices.showChangelog.value,
    )) {
        ShellLaunchLayer.BULLETIN -> notices.bulletins.Dialog()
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
