// l10n-ignore-file
package com.xjtu.toolbox.auth

import com.xjtu.toolbox.account.BrowserCookieInstall
import com.xjtu.toolbox.plugin.PluginCasSite
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.IO
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.io.IOException

/** 单个插件声明站点的隔离 CAS 会话绑定。 */
internal class PluginCasBinding(
    val pluginId: String,
    val versionCode: Int,
    val site: PluginCasSite,
    val throughVpn: Boolean,
    val client: CasClient,
    var login: LandingCasLogin? = null,
) {
    // 独立于 pluginCasLock，避免登录/MFA 阻塞其它插件注销或 Cookie 快照，同时防止同客户端并发 withCasCaller。
    val authLock = Mutex()
}

internal fun pluginSiteKey(pluginId: String, siteId: String): String = "plugin:$pluginId:$siteId"

/**
 * 为插件打开 WebVPN 准备独立的网关登录态（即使未声明 `webCasSites`）。
 *
 * 锁顺序：`pluginWebVpnLock` -> `pluginCasLock`，绝不在持有 `pluginCasLock` 时等待网络 I/O。
 */
internal suspend fun CampusSession.ensurePluginWebVpn(interactive: Boolean = true): CasClient =
    withContext(Dispatchers.IO) {
        inSession {
            pluginWebVpnLock.withLock {
                val isolated = pluginCasLock.withLock {
                    lifetime.ensureActive()
                    pluginWebVpnClient ?: run {
                        val codec = gatewayCodec ?: throw IOException("WebVPN 未配置")
                        val created = createPluginIsolatedClient(PluginWebVpnOrigins(codec))
                        pluginWebVpnClient = created
                        created
                    }
                }
                ensureGateway(isolated, interactive)
                isolated
            }
        }
    }

/**
 * 在打开 web 插件前按声明准备统一认证会话。
 *
 * - `throughVpn = true` 时先确保网关已登录，失败（含取消与认证失效）原样上抛以便界面提示。
 * - 各声明站点的登录失败按 Android `PluginWebScreen` 策略单站隔离，不阻塞页面打开。
 */
internal suspend fun CampusSession.preparePluginWebSession(
    pluginId: String,
    versionCode: Int,
    sites: List<PluginCasSite>,
    throughVpn: Boolean,
    interactive: Boolean = true,
) = withContext(Dispatchers.IO) {
    inSession {
        if (throughVpn) {
            ensurePluginWebVpn(interactive)
        }
        for (site in sites) {
            val siteViaVpn = throughVpn || (site.mustUseWebVpn && cachedOnCampusForPlugin() != true)
            try {
                val binding = getOrCreatePluginBinding(pluginId, versionCode, site, siteViaVpn)
                val keyName = pluginSiteKey(pluginId, site.id)
                binding.authLock.withLock {
                    currentCoroutineContext().ensureActive()
                    lifetime.ensureActive()
                    val stillRegistered = pluginCasLock.withLock { pluginCasSessions[keyName] === binding }
                    if (!stillRegistered) return@withLock
                    if (siteViaVpn) ensureGateway(binding.client, interactive)
                    val entryHost = (binding.client.isolatedOrigins as? PluginCasSiteOrigins)?.entryHost
                        ?: throw IOException("插件站点入口地址无效")
                    val login = LandingCasLogin(
                        site.entryUrl,
                        entryHost,
                        binding.client,
                        visitor,
                        key,
                        requireHttpsCredentials = true,
                    )
                    authenticate(login, keyName, site.id, interactive)
                    pluginCasLock.withLock {
                        if (lifetime.isActive && pluginCasSessions[keyName] === binding) {
                            binding.login = login
                        }
                    }
                }
            } catch (cancel: CancellationException) {
                throw cancel
            } catch (_: Exception) {
                // 单站预登录失败不影响页面继续打开（与 Android PluginWebScreen 保持一致）。
            }
        }
    }
}

private suspend fun CampusSession.getOrCreatePluginBinding(
    pluginId: String,
    versionCode: Int,
    site: PluginCasSite,
    throughVpn: Boolean,
): PluginCasBinding {
    val key = pluginSiteKey(pluginId, site.id)
    var oldToClose: CasClient? = null
    val binding = pluginCasLock.withLock {
        lifetime.ensureActive()
        val existing = pluginCasSessions[key]
        if (existing != null &&
            existing.versionCode == versionCode &&
            existing.site == site &&
            existing.throughVpn == throughVpn
        ) {
            return@withLock existing
        }
        val codec = if (throughVpn) gatewayCodec ?: throw IOException("WebVPN 未配置") else null
        val origins = PluginCasSiteOrigins(site, codec)
        val isolated = createPluginIsolatedClient(origins)
        val created = PluginCasBinding(pluginId, versionCode, site, throughVpn, isolated)
        oldToClose = pluginCasSessions.put(key, created)?.client
        created
    }
    oldToClose?.close()
    return binding
}

/** 导出插件网页单次导航所需的 Cookie 安装指令（严格隔离插件、版本与直连/网关模式）。 */
internal suspend fun CampusSession.pluginWebBrowserCookies(
    pluginId: String,
    versionCode: Int,
    sites: List<PluginCasSite>,
    destination: String,
    throughVpn: Boolean,
    allowedHosts: Set<String>,
): List<BrowserCookieInstall> {
    val host = validatedPluginBrowserHost(destination) ?: return emptyList()
    return inSession {
        val result = linkedMapOf<Pair<String, String>, BrowserCookieInstall>()
        val record: (BrowserCookieInstall) -> Unit = { recordBrowserCookieInstall(result, it) }
        val ok = if (throughVpn) {
            collectPluginVpnCookies(pluginId, versionCode, destination, host, record)
        } else {
            collectPluginDirectCookies(pluginId, versionCode, sites, allowedHosts, record)
        }
        if (!ok) return@inSession emptyList()
        currentCoroutineContext().ensureActive()
        lifetime.ensureActive()
        result.values.toList()
    }
}

private fun validatedPluginBrowserHost(destination: String): String? {
    if (!destination.startsWith("https://")) return null
    if (destination.any { it.isWhitespace() || it.isISOControl() || it == '\\' }) return null
    val target = casUrlOrNull(destination)?.takeIf { it.isCasOrigin() } ?: return null
    val host = target.host.lowercase()
    val authority = destination.drop(8).takeWhile { it !in "/?#" }.lowercase()
    return host.takeIf { authority == host || authority == "$host:443" }
}

private fun recordBrowserCookieInstall(
    result: MutableMap<Pair<String, String>, BrowserCookieInstall>,
    install: BrowserCookieInstall,
) {
    val name = install.line.substringBefore('=')
    val attrs = install.line.substringAfter(';', "").split(';')
    val domain = attrs.firstOrNull { it.trim().startsWith("Domain=", true) }
        ?.substringAfter('=')?.trim()?.lowercase().orEmpty()
    val path = attrs.firstOrNull { it.trim().startsWith("Path=", true) }
        ?.substringAfter('=')?.trim() ?: "/"
    val key = install.url to "$name|$domain|$path"
    if (key !in result) result[key] = install
}

private suspend fun CampusSession.collectPluginVpnCookies(
    pluginId: String,
    versionCode: Int,
    destination: String,
    host: String,
    record: (BrowserCookieInstall) -> Unit,
): Boolean {
    if (!host.equals(CampusSession.WEBVPN_HOST, ignoreCase = true)) return false
    val issuer = destination.substringBefore('#')
    val clients = pluginCasLock.withLock {
        buildList {
            pluginWebVpnClient?.let(::add)
            pluginCasSessions.values
                .filter { it.pluginId == pluginId && it.versionCode == versionCode && it.throughVpn }
                .forEach { add(it.client) }
        }.distinct()
    }
    for (c in clients) {
        for (line in c.officialBrowserCookies(issuer)) {
            BrowserCookieInstall.forIssuer(issuer, line)?.let(record)
        }
    }
    return true
}

private suspend fun CampusSession.collectPluginDirectCookies(
    pluginId: String,
    versionCode: Int,
    sites: List<PluginCasSite>,
    allowedHosts: Set<String>,
    record: (BrowserCookieInstall) -> Unit,
): Boolean {
    if (allowedHosts.isEmpty() || sites.isEmpty()) return false
    val clients = pluginCasLock.withLock {
        pluginCasSessions.values
            .filter {
                it.pluginId == pluginId &&
                    it.versionCode == versionCode &&
                    !it.throughVpn &&
                    it.site in sites
            }
            .map { it.client }
            .distinct()
    }
    for (c in clients) {
        for ((url, line) in c.pluginSiteCookies(allowedHosts)) {
            BrowserCookieInstall.forPluginSite(url, line, allowedHosts)?.let(record)
        }
    }
    return true
}

/** 注销并关闭指定插件的全部隔离站点会话（在锁外关闭底层客户端）。 */
internal suspend fun CampusSession.unregisterPluginSites(pluginId: String) {
    val removed = pluginCasLock.withLock {
        val keys = pluginCasSessions.entries
            .filter { it.value.pluginId == pluginId }
            .map { it.key }
        keys.mapNotNull { pluginCasSessions.remove(it)?.client }
    }
    removed.forEach { it.close() }
}
