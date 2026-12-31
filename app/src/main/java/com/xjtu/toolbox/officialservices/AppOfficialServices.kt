package com.xjtu.toolbox.officialservices

import android.security.NetworkSecurityPolicy
import android.util.Log
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.viewmodel.compose.viewModel
import coil3.compose.AsyncImage
import coil3.compose.AsyncImagePainter
import com.xjtu.toolbox.R
import com.xjtu.toolbox.account.AccountContext
import com.xjtu.toolbox.app.l10n.AppStrings
import com.xjtu.toolbox.auth.AccessMode
import com.xjtu.toolbox.auth.AccountSwitchedException
import com.xjtu.toolbox.auth.SessionManager
import com.xjtu.toolbox.auth.SiteSession
import com.xjtu.toolbox.auth.YwtbToken
import com.xjtu.toolbox.auth.ensureYwtbWebSso
import com.xjtu.toolbox.data.DataCache
import com.xjtu.toolbox.platform.showBriefMessage
import com.xjtu.toolbox.webvpn.WebVpnUtil
import io.github.dzhz.ui.controls.Icon
import io.github.dzhz.ui.glass.GlassToolbarActionButton
import java.io.IOException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody

/**
 * 官方服务在安卓上的接线。页面、目录解析和收藏都在 `:feature:campus`，这里只给安卓才有的部分：
 * 登录会话、按账号分开的磁盘缓存、系统的明文策略、校内外判定、图标加载。
 *
 * 点服务在内置浏览器里打开，带着统一认证的登录态（TGC 由浏览器页注入）。进页时先把它补新一次
 * （[ensureYwtbWebSso]，5 分钟内不重复，前台登录、可能弹短信）：各站点会话比 TGC 活得久，不补就常常是过期的。
 */
@Composable
fun AppOfficialServicesPage(
    site: SiteSession,
    manager: SessionManager?,
    onBack: () -> Unit,
    onOpen: (String) -> Unit,
) {
    val appContext = LocalContext.current.applicationContext
    // 订阅访问模式：切换校内外时按钮文字和实际打开方式一起变
    val accessMode by (manager?.currentAccessMode ?: remember { MutableStateFlow(AccessMode.NORMAL) }).collectAsState()
    OfficialServicesDirectoryScreen(
        vm = viewModel {
            OfficialServicesDirectoryViewModel(AppOfficialServicesSource(site) { DataCache(appContext, it) }, Dispatchers.IO)
        },
        onBack = onBack,
        onOpen = onOpen,
        offCampus = accessMode == AccessMode.WEBVPN,
        toVpnUrl = { WebVpnUtil.toVpnUrl(it) },
        // 直接问系统（WebView 也按它拦），不另抄一份 network_security_config.xml 的白名单
        cleartextAllowed = { NetworkSecurityPolicy.getInstance().isCleartextTrafficPermitted(it) },
        showMessage = { showBriefMessage(it) },
        renderIcon = { url, tint, modifier, loaded ->
            AsyncImage(
                model = url,
                contentDescription = null,
                colorFilter = tint,
                modifier = modifier,
                onState = { loaded(it is AsyncImagePainter.State.Success) },
            )
        },
        warmUpKey = manager,
        warmUpSso = { manager?.ensureYwtbWebSso() },
        onWarmUpFailure = { Log.w("OfficialServices", "web SSO warm-up failed: ${it.message}") },
        topBarActions = { openAfterWarmUp ->
            // 齿轮直接进移动交大，宫格之外的入口（专区、临时活动）在那里自己找
            GlassToolbarActionButton(onClick = { openAfterWarmUp(OfficialServicesQuery.ORIGIN) }) {
                // 校徽上的 18 齿齿轮圈。用 Icon 才会跟主题变色，矢量里的白色只是占位
                Icon(
                    painter = painterResource(R.drawable.ic_superapp_gear),
                    contentDescription = AppStrings.current.officialOpenInBrowserDesc,
                    modifier = Modifier.size(22.dp),
                )
            }
        },
    )
}

/** 一网通办的目录接口，认 CAS 签发的 `x-id-token`（由 [com.xjtu.toolbox.auth.YwtbSession] 注入），失效时自动重登再重放。 */
private class AppOfficialServicesSource(
    private val site: SiteSession,
    /** DataCache 的目录在构造时绑定账号，传进来的就是这一轮所属的那个。 */
    private val cache: (accountId: String?) -> DataCache,
) : OfficialServicesSource {
    override fun accountSnapshot() = OfficialServicesAccountSnapshot(
        AccountContext.switchEpoch, AccountContext.activeAccountId, site.manager?.accountSuffix,
    )

    override fun readCache(accountId: String?): String? = cache(accountId).getStale(OfficialServicesQuery.CACHE_KEY)

    override fun writeCache(accountId: String?, raw: String) {
        cache(accountId).put(OfficialServicesQuery.CACHE_KEY, raw)
    }

    /**
     * 重认证与重放都绑在 [accountEpoch] 上，中途切号抛 [AccountSwitchedException]，不会拿新账号的令牌配旧账号的学号。
     * 学号头在发送前还会由 YwtbSession.decorateRequest 按实际附上的令牌重写，两个身份头始终出自同一份令牌。
     */
    override suspend fun fetchRaw(accountEpoch: Long): String {
        val request = Request.Builder()
            .url(OfficialServicesQuery.URL)
            .apply {
                val subject = site.localToken["id_token"]?.let(YwtbToken::subject)
                OfficialServicesQuery.headers(subject).forEach { (name, value) -> header(name, value) }
            }
            .post(OfficialServicesQuery.BODY.toRequestBody(OfficialServicesQuery.CONTENT_TYPE.toMediaType()))
            .build()
        val response = site.executeWithReAuth(request, accountEpoch = accountEpoch)
        return withContext(Dispatchers.IO) {
            response.use {
                val body = it.body.string()
                if (!it.isSuccessful) throw IOException(AppStrings.current.officialLoadFailedHttp(it.code))
                body
            }
        }
    }

    override fun <T> withAccountLock(block: () -> T): T = synchronized(AccountContext) { block() }

    override fun isAccountSwitch(error: Throwable): Boolean = error is AccountSwitchedException
}
