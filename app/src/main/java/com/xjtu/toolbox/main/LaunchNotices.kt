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
import androidx.compose.ui.platform.LocalContext
import com.xjtu.toolbox.BuildConfig
import com.xjtu.toolbox.bulletin.Bulletin
import com.xjtu.toolbox.bulletin.MobileBulletins
import com.xjtu.toolbox.bulletin.BulletinRules
import com.xjtu.toolbox.data.CredentialStore
import com.xjtu.toolbox.update.AppChangelog
import com.xjtu.toolbox.update.AppUpdateInfo
import com.xjtu.toolbox.update.AppUpdater
import com.xjtu.toolbox.update.AutoUpdateDialog
import com.xjtu.toolbox.update.UpdateNoticeDialog
import com.xjtu.toolbox.update.UpdateTrack
import com.xjtu.toolbox.shell.ShellLaunchLayer
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch

/** 启动时的公告（首页堆叠条 + 最重要的一条弹框）、自动检查到的新版本、本地更新日志。 */
@Stable
class LaunchNotices(
    private val context: Context,
    private val credentialStore: CredentialStore,
    private val scope: CoroutineScope,
) {
    internal val bulletins = MobileBulletins(
        BuildConfig.VERSION_NAME, BuildConfig.VERSION_CODE, scope,
        openUrl = { openUrl(it) }, openUpdate = ::openPendingUpdate,
        synthetic = {
            pendingUpdate?.let { info ->
                BulletinRules.syntheticUpdate(info.version, info.channel)
                    .takeUnless { credentialStore.isUpdateNoticeSeen(it.id) }
            }
        },
        dismissUpdate = { credentialStore.markUpdateNoticeSeen(it) },
    )

    /** 上一次运行的版本；全新安装为 null。 */
    val previousRunVersion: String? = credentialStore.lastRunVersion

    /** 自上次已见之后的全部新版本更新日志，堆叠展示。 */
    val pendingChangelog = AppChangelog.since(credentialStore.lastSeenChangelogVersion ?: previousRunVersion)

    /** 全新安装不弹更新日志。 */
    val showChangelog = mutableStateOf(pendingChangelog.isNotEmpty() && previousRunVersion != null)

    /** 首页顶部的公告堆叠条。 */
    val heroBulletins: List<Bulletin> get() = bulletins.visible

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
        bulletins.refresh()

        var update: AppUpdateInfo? = null
        if (System.currentTimeMillis() - credentialStore.lastAutoUpdateCheckAt >= AppUpdater.AUTO_CHECK_INTERVAL_MS) {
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
        bulletins.finishLaunch()
        if (!bulletins.showing && update != null && !credentialStore.isUpdateNoticeSeen(autoSeenKey(update))) {
            autoUpdate = update
        }
        checkFinished = true
    }

    fun onHeroTap(bulletin: Bulletin) = bulletins.onHeroTap(bulletin)
    fun dismissHero(bulletin: Bulletin) = bulletins.dismiss(bulletin)

    internal fun dismissAutoUpdate() {
        autoUpdate?.let { credentialStore.markUpdateNoticeSeen(autoSeenKey(it)) }
        autoUpdate = null
        bulletins.updateHero()
    }

    internal fun dismissChangelog() {
        credentialStore.lastSeenChangelogVersion = BuildConfig.VERSION_NAME
        showChangelog.value = false
    }

    /**
     * 强制更新是公告指定要升到正式版，不能把开了预览开关的人引到预览版上。
     * Dev 应用例外：正式版是主应用的包，装上是另一个应用、修不了它自己，只能取开发版（#926）。
     */
    private fun openPendingUpdate(fallbackUrl: String?) {
        pendingUpdate?.let {
            autoUpdate = it
            return
        }
        val track = if (BuildConfig.IS_DEV_APP) UpdateTrack.DEV else UpdateTrack.STABLE
        scope.launch {
            runCatching { AppUpdater.fetchLatest(credentialStore.updateChannel, track) }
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

@Composable
fun rememberLaunchNotices(credentialStore: CredentialStore): LaunchNotices {
    val context = LocalContext.current.applicationContext
    val scope = rememberCoroutineScope()
    val notices = remember { LaunchNotices(context, credentialStore, scope) }
    LaunchedEffect(notices) {
        notices.check()
        // 冷启动对完账之后才开始跟：收纳里清除一条公告，首页公告条立刻撤下
        notices.bulletins.observeInbox()
    }
    return notices
}

/** 启动弹框，同一刻只弹优先级最高的一个（WindowBottomSheet 叠两层会互相顶掉）。 */
@Composable
fun LaunchNoticeDialogs(notices: LaunchNotices) {
    val update = notices.autoUpdate
    when (ShellLaunchLayer.layer(
        bulletin = notices.bulletins.showing,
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
