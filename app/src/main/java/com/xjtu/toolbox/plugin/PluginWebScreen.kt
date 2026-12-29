package com.xjtu.toolbox.plugin

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import android.util.Log
import com.xjtu.toolbox.auth.AppLoginState
import com.xjtu.toolbox.browser.BrowserScreen
import com.xjtu.toolbox.webvpn.WebVpnUtil
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.OkHttpClient
import com.xjtu.toolbox.app.l10n.AppStrings

/**
 * web 插件的那一页：就是盒子自己的内置浏览器，外面套一层「地址准备」。
 *
 * - `useVpn = false`：直接打开清单里的 `web.startUrl`；
 * - `useVpn = true`：先探一次 WebVPN 登录态（失效就在 App 内重登），
 *   再把地址改写成网关地址（`WebVpnUtil.getVpnUrl`），校外也能开。
 *
 * 网页本身完全在 [BrowserScreen] 里跑，缓存、Cookie、下载、无痕这些跟盒子其它网页一致。
 */
@Composable
internal fun PluginWebScreen(
    pluginId: String,
    loginState: AppLoginState,
    demo: Boolean,
    onBack: () -> Unit,
) {
    val context = LocalContext.current
    val manager = remember { PluginManager.get(context) }
    var state by remember(pluginId) { mutableStateOf<WebState>(WebState.Loading) }
    var pluginName by remember(pluginId) { mutableStateOf(AppStrings.current.pluginDefaultTitle) }

    LaunchedEffect(pluginId) {
        state = resolveWebState(manager, pluginId, loginState, demo) { pluginName = it }
    }

    when (val current = state) {
        // 加载与出错都带顶栏：WebVPN 探活慢的时候也能返回
        WebState.Loading, is WebState.Error -> PluginWebStatusPage(
            title = pluginName,
            error = (current as? WebState.Error)?.message,
            onBack = onBack,
        )

        is WebState.Ready -> BrowserScreen(
            initialUrl = current.url,
            allowedOrigins = current.origins,
            allowSubdomains = current.allowSubdomains,
            cookieClient = current.cookies.clients.firstOrNull(),
            extraCookieClients = current.cookies.clients.drop(1),
            extraCookieDomains = current.cookies.hosts,
            expectedAccountEpoch = current.cookies.accountEpoch,
            demoProfile = demo,
            onBack = onBack,
        )
    }
}

/** 读插件记录并准备好要打开的地址；拿到名字就先通过 [onName] 报出去，出错页顶栏要用。 */
private suspend fun resolveWebState(
    manager: PluginManager,
    pluginId: String,
    loginState: AppLoginState,
    demo: Boolean,
    onName: (String) -> Unit,
): WebState {
    val record = withContext(Dispatchers.IO) {
        // 冷启动直接深链进来时 registry 还没读过
        runCatching { manager.refresh() }
        manager.records.firstOrNull { it.id == pluginId }
    }
    val manifest = record?.manifest
    if (record == null || manifest == null) return WebState.Error(AppStrings.current.pluginWebNotFound)
    onName(manifest.name)
    if (!record.enabled) return WebState.Error(AppStrings.current.pluginWebDisabled)
    val startUrl = manifest.webStartUrl
    if (startUrl.isBlank()) return WebState.Error(AppStrings.current.pluginWebNoUrl)

    if (demo && (manifest.webVpn == "required" || WebVpnUtil.isWebVpnUrl(startUrl))) {
        return WebState.Error(AppStrings.current.pluginWebNeedLogin)
    }
    val cookies = if (demo) SiteCookies() else prepareCasSites(manager, record, loginState)
    if (demo || !record.webVpnEnabled()) {
        return WebState.Ready(
            url = startUrl,
            origins = manifest.webOrigins,
            allowSubdomains = manifest.webAllowSubdomains,
            cookies = cookies,
        )
    }

    // WebVPN：探活；失效的话 ensureWebVpnClient 会在 App 内重新登录一次
    val client = withContext(Dispatchers.IO) {
        runCatching { loginState.ensureWebVpnClient() }.getOrNull()
    }
    // 走 WebVPN 时页面全在网关域名下，白名单只能按网关放行
    // （网关本身就是边界，能访问什么由学校决定）
    return if (client != null) {
        WebState.Ready(
            url = WebVpnUtil.getVpnUrl(startUrl),
            origins = listOf(WebVpnUtil.GATEWAY_ORIGIN),
            allowSubdomains = true,
            cookies = cookies,
        )
    } else {
        WebState.Error(AppStrings.current.pluginWebVpnFailed)
    }
}

/**
 * 关联的统一认证站点（#631）：打开页面前先替用户把登录备好（会弹 MFA，用户在场正合适）。
 * 会话 cookie 不在这里注入——交给 BrowserScreen 的统一同步：它在网页存储清理屏障
 * （WebViewAccountStorage.awaitReady）完成之后、首载之前注入，按 loadAllForHost 取整主机
 * 的 cookie，并带全 Domain / Path / Expires / Secure 属性；手动注入会被清理流程删掉。
 * 直连与 WebVPN 各有一份 cookie 仓库，声明的站点分布两边时逐个 client 都要同步。
 */
private suspend fun prepareCasSites(manager: PluginManager, record: PluginRecord, loginState: AppLoginState): SiteCookies {
    val manifest = record.manifest
    val sites = manifest.casSites.filter { it.id in manifest.webCasSites }
    if (sites.isEmpty()) return SiteCookies()
    return withContext(Dispatchers.IO) {
        val sm = loginState.sessionManager
        // 凭据与代数取原子快照：必然同属一个账号。BrowserScreen 的存储屏障用这份代数做校验，
        // 收集之后到屏障完成之间切了账号，旧账号的 cookie 不许进新账号的存储
        val snapshot = sm?.credentialsWithEpoch()
        val epoch = snapshot?.second ?: com.xjtu.toolbox.account.AccountContext.switchEpoch
        val sessions = sites.mapNotNull { site ->
            val session = sm?.let { runCatching { manager.siteSession(it, record.id, record.versionCode, site) }.getOrNull() }
                ?: return@mapNotNull null
            snapshot?.first?.let { creds ->
                try {
                    session.ensureLogin(creds.first, creds.second, userInitiated = true, accountEpoch = epoch)
                } catch (e: kotlinx.coroutines.CancellationException) {
                    throw e
                } catch (e: Exception) {
                    Log.w("PluginWeb", "插件站点 ${site.id} 登录失败：${e.message}") // l10n-ignore
                }
            }
            session
        }
        SiteCookies(
            clients = sessions.map { it.client }.distinctBy { it.cookieJar },
            hosts = sites.flatMap { it.domains.ifEmpty { listOfNotNull(it.entryUrl.toHttpUrlOrNull()?.host) } }.distinct(),
            accountEpoch = epoch,
        )
    }
}

/** 关联站点的会话 client（按 cookie 仓库去重）、要同步的主机，以及收集时的账号代数。 */
private data class SiteCookies(
    val clients: List<OkHttpClient> = emptyList(),
    val hosts: List<String> = emptyList(),
    val accountEpoch: Long = com.xjtu.toolbox.account.AccountContext.switchEpoch,
)

/** 地址准备到哪一步了。 */
private sealed interface WebState {
    data object Loading : WebState

    data class Ready(
        val url: String,
        val origins: List<String>,
        val allowSubdomains: Boolean,
        val cookies: SiteCookies,
    ) : WebState

    data class Error(val message: String) : WebState
}
