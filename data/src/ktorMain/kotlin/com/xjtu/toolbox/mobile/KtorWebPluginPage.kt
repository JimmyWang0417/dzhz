package com.xjtu.toolbox.mobile

import com.xjtu.toolbox.data.l10n.DataStrings
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import com.xjtu.toolbox.account.Account
import com.xjtu.toolbox.account.AccountSnapshot
import com.xjtu.toolbox.account.BrowserSessionHandoff
import com.xjtu.toolbox.auth.casUrlOrNull
import com.xjtu.toolbox.auth.isSchoolCookieSubdomain
import com.xjtu.toolbox.browser.BrowserReturnPositions
import com.xjtu.toolbox.lms.KtorLmsIdentity
import com.xjtu.toolbox.main.MainTabState
import com.xjtu.toolbox.main.MobileEmbeddedBrowserPage
import com.xjtu.toolbox.nav.AppNavigator
import com.xjtu.toolbox.nav.AppRoute
import com.xjtu.toolbox.plugin.PluginWebStatusPage
import com.xjtu.toolbox.plugin.webTarget
import com.xjtu.toolbox.plugin.webVpnEnabled
import io.github.dzhz.ui.page.LocalPageVisible
import com.xjtu.toolbox.webvpn.CampusWebVpnCodec
import com.xjtu.toolbox.webvpn.WebVpnUrl
import kotlinx.coroutines.CancellationException

@Composable
internal fun KtorWebPluginRoute(
    platform: KtorMobilePlatform,
    route: AppRoute.PluginWeb,
    navigator: AppNavigator,
    mainTabs: MainTabState,
    tabId: String?,
    identity: AccountSnapshot,
    active: Account?,
    epoch: Long,
    vpn: CampusWebVpnCodec,
    plugins: KtorPluginsHandle,
    pluginPositions: BrowserReturnPositions,
    lmsIdentity: KtorLmsIdentity,
    onBack: () -> Unit,
    renderBrowser: @Composable (MobileEmbeddedBrowserPage, () -> Boolean) -> Unit,
) {
    val accounts = platform.accounts
    val signal = LocalPageVisible.current
    val visible = { navigator.isVisibleRoute(mainTabs, route, tabId, signal.value) }
    if (visible() && identity.ready && !identity.unavailable) {
        key(route, epoch, active?.accountId) {
            var page by remember { mutableStateOf<MobileEmbeddedBrowserPage?>(null) }
            var failure by remember { mutableStateOf<String?>(null) }
            var pluginName by remember { mutableStateOf(DataStrings.current.pluginDefaultTitle) }
            LaunchedEffect(Unit) {
                try {
                    val session = plugins.webRecord(route.pluginId)
                    if (!visible()) return@LaunchedEffect
                    pluginName = session.record.manifest.name
                    check(session.current())
                    if (active == null && (session.record.manifest.webVpn == "required" ||
                            WebVpnUrl.isWebVpnUrl(session.record.manifest.webStartUrl))
                    ) {
                        failure = DataStrings.current.pluginWebNeedLogin
                        return@LaunchedEffect
                    }
                    val useVpn = active != null && session.record.webVpnEnabled()
                    val declaredSites = session.record.manifest.casSites.filter {
                        it.id in session.record.manifest.webCasSites
                    }
                    val entry = session.record.webTarget(
                        WebVpnUrl.GATEWAY_ORIGIN, vpn::toVpnUrl, demo = active == null,
                    )
                    val previous = pluginPositions.take(route, session.record)
                    val startUrl = previous ?: entry.url
                    val pluginHandoff = if (active != null && (useVpn || declaredSites.isNotEmpty())) {
                        try {
                            accounts.preparePluginWebSession(
                                epoch, active.accountId, session.record, throughVpn = useVpn,
                            )
                        } catch (cancel: CancellationException) {
                            throw cancel
                        } catch (_: Exception) {
                            if (useVpn) {
                                failure = DataStrings.current.pluginWebVpnFailed
                                return@LaunchedEffect
                            }
                        }
                        if (!visible() || !session.current() || !accounts.ownsSession(epoch, active.accountId)) {
                            return@LaunchedEffect
                        }
                        val allowedCookieHosts = if (useVpn) {
                            listOf(WebVpnUrl.INSTITUTION)
                        } else {
                            declaredSites
                                .flatMap { site ->
                                    site.domains.ifEmpty {
                                        listOfNotNull(casUrlOrNull(site.entryUrl)?.host)
                                    }
                                }
                                .map { it.lowercase().removePrefix(".").removeSuffix(".") }
                                .filter { host ->
                                    host.isNotEmpty() &&
                                        host != "login.xjtu.edu.cn" &&
                                        host != "cas.xjtu.edu.cn" &&
                                        isSchoolCookieSubdomain(host)
                                }
                                .distinct()
                                .take(32)
                        }
                        if (allowedCookieHosts.isNotEmpty()) {
                            allowedCookieHosts to BrowserSessionHandoff(
                                destination = startUrl,
                                current = {
                                    visible() && session.current() &&
                                        accounts.ownsSession(epoch, active.accountId)
                                },
                            ) {
                                accounts.pluginWebBrowserCookies(
                                    epoch,
                                    active.accountId,
                                    session.record,
                                    startUrl,
                                    useVpn,
                                    allowedCookieHosts.toSet(),
                                )
                            }
                        } else {
                            null
                        }
                    } else {
                        null
                    }
                    val opened = platform.browser.openPage(
                        KtorBrowserOpenSpec(
                            startUrl = startUrl,
                            thenUrl = "",
                            staticLink = true,
                            epoch = epoch,
                            accountId = active?.accountId,
                            target = entry,
                            plugin = session,
                            pluginVisible = visible,
                            handoff = pluginHandoff?.second,
                            pluginCookieHosts = pluginHandoff?.first,
                        ),
                        lmsIdentity,
                    )
                    page = opened
                    try {
                        session.awaitRemoval()
                    } finally {
                        if (session.current() && navigator.backStack.any { it === route } &&
                            opened.actionUrl(vpn) != null
                        ) {
                            pluginPositions.save(route, session.record, opened.url)
                        }
                    }
                    page = null
                    failure = DataStrings.current.ktorWebPluginPagePluginHasChangedOpenAgain
                } catch (cancel: CancellationException) {
                    throw cancel
                } catch (_: Exception) {
                    failure = DataStrings.current.ktorWebPluginPageCheckThatPluginInstalledEnabled
                }
            }
            val current = page
            if (current == null) PluginWebStatusPage(pluginName, failure, onBack)
            else renderBrowser(current, visible)
        }
    }
}
