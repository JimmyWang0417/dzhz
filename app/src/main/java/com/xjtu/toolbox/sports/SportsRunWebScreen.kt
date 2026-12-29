package com.xjtu.toolbox.sports

import com.xjtu.toolbox.app.l10n.AppStrings
import android.Manifest
import android.content.pm.PackageManager
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import com.xjtu.toolbox.platform.showBriefMessage
import androidx.compose.runtime.*
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalContext
import com.xjtu.toolbox.account.AccountContext
import com.xjtu.toolbox.auth.SiteSession
import com.xjtu.toolbox.browser.BrowserScreen
import com.xjtu.toolbox.browser.BrowserSitePolicy
import com.xjtu.toolbox.fitness.SportsRunWeb
import com.xjtu.toolbox.plugin.PluginManager
import com.xjtu.toolbox.plugin.PluginWebUi
import io.github.dzhz.ui.theme.LocalIsDarkTheme
import com.xjtu.toolbox.util.WebViewAccountStorage
import top.yukonga.miuix.kmp.theme.MiuixTheme

/**
 * 实时乐跑：用内置浏览器打开学校原网页。浏览器按 [BrowserSitePolicy] 只放行本站、给定位授权、
 * 确认开跑后维持网页定位并在离开前确认；本页只负责入口地址、本站 cookie 租约和外观插件脚本。
 */
@Composable
internal fun SportsRunWebScreen(site: SiteSession?, accountId: String, onClose: (ran: Boolean) -> Unit) {
    // 跑步时盯着地图和按钮，小岱扒在边上碍事（#1170）
    com.xjtu.toolbox.agent.PidaiHideOrb()
    val context = LocalContext.current
    // 原生实时跑步已下线：清掉旧版本留下的加密草稿，避免它们占空间。
    remember(accountId) { runCatching { java.io.File(context.filesDir, "sports_run").deleteRecursively() } }
    val epoch = remember { AccountContext.switchEpoch }
    fun matchingAccount() = AccountContext.switchEpoch == epoch &&
        (AccountContext.activeAccountId == null || AccountContext.activeAccountId == accountId)
    key(site, accountId, epoch) {
        MobileSportsRunWebScreen(entry = {
            check(site != null) { AppStrings.current.sportsWebNotReady }
            check(matchingAccount()) { AppStrings.current.sportsWebAccountSwitched }
            SportsRunWeb.entry(site.localToken.toMap())
        }, onClose = onClose) { entry ->
            SportsRunBrowser(site, entry, ::matchingAccount, onClose)
        }
    }
}

@Composable
private fun SportsRunBrowser(site: SiteSession?, entry: String, matchingAccount: () -> Boolean, onClose: (Boolean) -> Unit) {
    val context = LocalContext.current
    // 仅在真实会话已就绪时请求通知，不阻塞返回导航或让弹窗与网页定位请求重叠。
    var permissionChecked by remember { mutableStateOf(false) }
    val notifications = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (!granted) showBriefMessage(AppStrings.current.sportsWebNoNotifWarn)
        permissionChecked = true
    }
    LaunchedEffect(Unit) {
        if (Build.VERSION.SDK_INT >= 33 &&
            context.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) notifications.launch(Manifest.permission.POST_NOTIFICATIONS)
        else permissionChecked = true
    }
    if (!permissionChecked) return
    var extension by remember { mutableStateOf<PluginWebUi?>(null) }
    var extensionLoaded by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) { extension = PluginManager.get(context).sportsRunUi(); extensionLoaded = true }
    if (!extensionLoaded) return
    val colors = MiuixTheme.colorScheme; val dark = LocalIsDarkTheme.current
    val cookies = remember { SportsRunCookies() }
    // 真进过跑步页才回头刷新成绩
    var ran by remember { mutableStateOf(false) }
    val policy = remember(extension, colors, dark) {
        BrowserSitePolicy(
            allowsNavigation = SportsRunWeb::allows,
            location = true,
            busy = { url -> isRunPage(url).also { if (it) ran = true } },
            leaveGuard = sportsRunBackConfirmationScript(),
            leaveMessage = SportsRunWeb.LEAVE_MESSAGE,
            pageScript = { url -> extension?.script(url, colors.background.toArgb(), colors.onSurface.toArgb(), colors.primary.toArgb(), dark) },
            active = { !WebViewAccountStorage.isClearing && matchingAccount() },
            prepare = { cookies.install(site) { !WebViewAccountStorage.isClearing && matchingAccount() } },
            release = cookies::release,
            bind = bindRunSession { !WebViewAccountStorage.isClearing && matchingAccount() },
        )
    }
    BrowserScreen(initialUrl = entry, allowedOrigins = listOf(SportsRunWeb.ORIGIN), policy = policy, onBack = { onClose(ran) })
}
