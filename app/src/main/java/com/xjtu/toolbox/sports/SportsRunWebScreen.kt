package com.xjtu.toolbox.sports

import android.Manifest
import android.content.pm.PackageManager
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import com.xjtu.toolbox.platform.showBriefMessage
import android.net.Uri
import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import top.yukonga.miuix.kmp.basic.Icon
import top.yukonga.miuix.kmp.basic.IconButton
import com.xjtu.toolbox.account.AccountContext
import com.xjtu.toolbox.auth.SiteSession
import com.xjtu.toolbox.browser.BrowserScreen
import com.xjtu.toolbox.browser.BrowserSitePolicy
import com.xjtu.toolbox.fitness.FitnessProtocol
import com.xjtu.toolbox.plugin.PluginManager
import com.xjtu.toolbox.plugin.PluginWebUi
import com.xjtu.toolbox.ui.components.ErrorState
import com.xjtu.toolbox.ui.theme.LocalIsDarkTheme
import com.xjtu.toolbox.util.WebViewAccountStorage
import top.yukonga.miuix.kmp.theme.MiuixTheme

internal const val SPORTS_RUN_WEB_ORIGIN = "https://tyxylp.xjtu.edu.cn"

internal fun isSportsRunWebOrigin(url: String): Boolean = runCatching {
    val uri = Uri.parse(url)
    uri.scheme == "https" && uri.host == "tyxylp.xjtu.edu.cn" &&
        uri.port in listOf(-1, 443) && uri.userInfo == null
}.getOrDefault(false)

/** The H5 App.onLaunch reads credentials from the hash query, then removes them from history. */
internal fun sportsRunWebEntry(tokens: Map<String, String>): String {
    check(FitnessProtocol.REQUIRED_LAUNCH_FIELDS.all { !tokens[it].isNullOrBlank() }) { "校园体育登录已失效，请重新进入。" }
    val query = Uri.Builder().apply {
        (FitnessProtocol.REQUIRED_LAUNCH_FIELDS + listOf("nonce", "login_type")).forEach { key ->
            tokens[key]?.takeIf(String::isNotBlank)?.let { appendQueryParameter(key, it) }
        }
    }.build().encodedQuery.orEmpty()
    return Uri.parse(FitnessProtocol.H5_HOME_URL).buildUpon()
        .encodedFragment("/pages/run/index?$query").build().toString()
}

/** 学校跑步页的路由在 hash 里；离开跑步页前需要确认。 */
internal fun isSportsRunActive(url: String): Boolean =
    runCatching { Uri.parse(url).fragment.orEmpty().substringBefore('?') }.getOrDefault("").contains("runing")

/** Active and paused/unfinished runs both need the explicit exit warning. */
internal fun sportsRunBackConfirmationScript(): String = """
    (function(){
      try{
        var p=getCurrentPages(),v=p[p.length-1].${'$'}vm;
        return !!(v.isStart||Number(v.runTime)>0);
      }catch(e){return true;}
    })();
""".trimIndent()

/**
 * 实时乐跑：用内置浏览器打开学校原网页。浏览器按 [BrowserSitePolicy] 只放行本站、给定位授权、
 * 开跑后由前台服务维持网页定位，离开前确认；本页只负责入口地址、本站 cookie 租约和外观插件脚本。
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
    val entry = remember(site, epoch) { runCatching {
        check(site != null) { "校园体育会话未就绪，请返回后重试。" }
        check(matchingAccount()) { "账号已切换，请重新进入。" }
        sportsRunWebEntry(site.localToken.toMap())
    } }
    Box(Modifier.fillMaxSize().testTag("sports-run-web")) {
        val failure = entry.exceptionOrNull()
        if (failure != null) Column(Modifier.fillMaxSize().statusBarsPadding()) {
            IconButton(onClick = { onClose(false) }, modifier = Modifier.padding(8.dp)) { Icon(Icons.AutoMirrored.Outlined.ArrowBack, "返回") }
            ErrorState(failure.message.orEmpty(), { onClose(false) })
        } else SportsRunBrowser(site, entry.getOrThrow(), ::matchingAccount, onClose)
    }
}

@Composable
private fun SportsRunBrowser(site: SiteSession?, entry: String, matchingAccount: () -> Boolean, onClose: (Boolean) -> Unit) {
    val context = LocalContext.current
    // 仅在真实会话已就绪时请求通知，不阻塞返回导航或让弹窗与网页定位请求重叠。
    var permissionChecked by remember { mutableStateOf(false) }
    val notifications = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (!granted) showBriefMessage("未允许通知，锁屏或切换应用可能中断定位。请保持亮屏。")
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
            bind = bindRunSession { !WebViewAccountStorage.isClearing && matchingAccount() },
            location = true,
            busy = { url -> isSportsRunActive(url).also { if (it) ran = true } },
            leaveGuard = sportsRunBackConfirmationScript(),
            leaveMessage = "退出后网页定位可能中断。请先在学校页面结束并保存跑步。",
            pageScript = { url -> extension?.script(url, colors.background.toArgb(), colors.onSurface.toArgb(), colors.primary.toArgb(), dark) },
            active = { !WebViewAccountStorage.isClearing && matchingAccount() },
            prepare = { cookies.install(site) { !WebViewAccountStorage.isClearing && matchingAccount() } },
            release = cookies::release,
        )
    }
    BrowserScreen(initialUrl = entry, allowedOrigins = listOf(SPORTS_RUN_WEB_ORIGIN), policy = policy, onBack = { onClose(ran) })
}
