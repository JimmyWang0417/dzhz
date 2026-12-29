package com.xjtu.toolbox.ios

import io.github.dzhz.ui.controls.Icon
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.unit.dp
import androidx.lifecycle.viewmodel.compose.viewModel
import com.xjtu.toolbox.account.AccountContext
import com.xjtu.toolbox.auth.AccountSwitchedException
import com.xjtu.toolbox.auth.LoginType
import com.xjtu.toolbox.browser.isSchoolHost
import com.xjtu.toolbox.campus.IosCampusSession
import com.xjtu.toolbox.campus.IosServiceIcons
import com.xjtu.toolbox.campus.iosWebVpn
import com.xjtu.toolbox.campus.isOffCampus
import com.xjtu.toolbox.campus.refreshWebSso
import com.xjtu.toolbox.campus.withAccountLock
import com.xjtu.toolbox.campus.ywtbRead
import com.xjtu.toolbox.demo.DEMO_UNAVAILABLE
import com.xjtu.toolbox.nav.AppRoute
import com.xjtu.toolbox.officialservices.OfficialServicesAccountSnapshot
import com.xjtu.toolbox.officialservices.OfficialServicesDirectoryScreen
import com.xjtu.toolbox.officialservices.OfficialServicesDirectoryViewModel
import com.xjtu.toolbox.officialservices.OfficialServicesQuery
import com.xjtu.toolbox.officialservices.OfficialServicesSource
import io.github.dzhz.ui.platform.BitmapLruCache
import io.github.dzhz.ui.platform.decodeImageForWidth
import com.xjtu.toolbox.platform.showBriefMessage
import io.github.dzhz.ui.feedback.ErrorState
import io.github.dzhz.ui.glass.GlassToolbarActionButton
import com.xjtu.toolbox.webvpn.WebVpnConverterScreen
import com.xjtu.toolbox.webvpn.WebVpnDenied
import com.xjtu.toolbox.ios.l10n.IosStrings

/** 官方服务目录的缓存，按账号分。 */
internal const val IOS_OFFICIAL_SERVICES_STORE = "official_services_cache"

private const val MAX_DIRECTORY_CHARS = 2 * 1024 * 1024

/** 移动交大首页：宫格里没有的入口在那里自己找。 */
private const val SUPERAPP_HOME = "https://superapp.xjtu.edu.cn"

@Composable
internal fun IosOfficialServicesPage(context: IosPageContext) {
    if (context.demo != null) {
        IosPageBox { ErrorState(message = DEMO_UNAVAILABLE, modifier = Modifier.fillMaxSize()) }
        return
    }
    IosSiteGate(context, LoginType.YWTB) { session ->
        val icons = remember(session) { IosIconLoader(IosServiceIcons(session)) }
        // 地址由目录和用户在详情里的选择定好了，浏览器不再替它改走 WebVPN
        val open: (String) -> Unit = { url -> if (session.isCurrent()) context.open(AppRoute.Browser(url, external = true)) }
        OfficialServicesDirectoryScreen(
            vm = viewModel { OfficialServicesDirectoryViewModel(IosDirectorySource(session)) },
            onBack = context.back,
            onOpen = open,
            toVpnUrl = iosWebVpn::toVpnUrl,
            // 学校网站的明文链接浏览器会先换成 HTTPS 打开，换不了时再提示
            cleartextAllowed = { host -> iosCleartextAllowed(host) || isSchoolHost(host) },
            showMessage = ::showBriefMessage,
            renderIcon = { url, tint, modifier, loaded ->
                val icon by produceState(icons.cached(url), url, icons) { if (value == null) value = icons.load(url) }
                SideEffect { loaded(icon != null) }
                icon?.let { Image(it, contentDescription = null, modifier = modifier, colorFilter = tint) }
            },
            warmUpKey = session,
            warmUpSso = { session.refreshWebSso() },
            resolveOffCampus = { session.isOffCampus(iosSettings.networkMode) { IosNetwork.online.value } },
            topBarActions = {
                GlassToolbarActionButton(onClick = { open(SUPERAPP_HOME) }) {
                    Icon(superAppGearIcon, contentDescription = IosStrings.current.webOpenSuperappDesc, modifier = Modifier.size(22.dp))
                }
            },
        )
    }
}

@Composable
internal fun IosWebVpnPage(context: IosPageContext) {
    WebVpnConverterScreen(
        codec = iosWebVpn,
        onOpenWithWebVpn = context::openWeb,
        onBack = context.back,
        onOpenApply = { context.openWeb(WebVpnDenied.APPLY_URL) },
    )
}

/** 图标先看内存，再看本机，最后才下载。只在主线程用。 */
private class IosIconLoader(private val icons: IosServiceIcons) {
    private val memory = BitmapLruCache(4L * 1024 * 1024)

    fun cached(url: String): ImageBitmap? = memory[url]

    suspend fun load(url: String): ImageBitmap? {
        val image = icons.bytes(url)?.let { decodeImageForWidth(it, ICON_WIDTH) } ?: return null
        memory[url] = image
        return image
    }

    private companion object {
        const val ICON_WIDTH = 256
    }
}

private class IosDirectorySource(private val session: IosCampusSession) : OfficialServicesSource {
    private val store by lazy { iosAccountStore(IOS_OFFICIAL_SERVICES_STORE, session.accountId) }

    override fun accountSnapshot() = OfficialServicesAccountSnapshot(
        AccountContext.switchEpoch, AccountContext.activeAccountId, AccountContext.suffixFor(session.accountId),
    )

    override fun readCache(accountId: String?): String? =
        if (accountId == session.accountId) store.getString(OfficialServicesQuery.CACHE_KEY) else null

    override fun writeCache(accountId: String?, raw: String) {
        if (accountId != session.accountId || !session.isCurrent() || raw.length > MAX_DIRECTORY_CHARS) return
        // 存不下不影响这次显示
        runCatching { store.putString(OfficialServicesQuery.CACHE_KEY, raw) }
    }

    override suspend fun fetchRaw(accountEpoch: Long): String {
        if (accountEpoch != session.epoch) throw AccountSwitchedException("")
        return session.ywtbRead(OfficialServicesQuery.URL, OfficialServicesQuery.BODY) { OfficialServicesQuery.headers(it) }
    }

    override fun <T> withAccountLock(block: () -> T): T = session.withAccountLock(block)

    override fun isAccountSwitch(error: Throwable): Boolean = error is AccountSwitchedException
}
