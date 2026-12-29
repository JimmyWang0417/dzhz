package com.xjtu.toolbox.officialservices

import com.xjtu.toolbox.app.l10n.AppStrings
import android.util.Log
import com.xjtu.toolbox.platform.showBriefMessage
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
import com.xjtu.toolbox.auth.AccessMode
import com.xjtu.toolbox.auth.SessionManager
import com.xjtu.toolbox.auth.SiteSession
import com.xjtu.toolbox.auth.ensureYwtbWebSso
import com.xjtu.toolbox.data.DataCache
import io.github.dzhz.ui.glass.GlassToolbarActionButton
import com.xjtu.toolbox.webvpn.WebVpnUtil
import kotlinx.coroutines.flow.MutableStateFlow
import top.yukonga.miuix.kmp.basic.Icon

/** 移动交大（superapp）首页：顶栏齿轮直开这一页，宫格里没有的入口在移动交大里自己找。 */
private const val SUPERAPP_HOME_URL = "https://superapp.xjtu.edu.cn"

/** APK 宿主：用原有站点会话、SSO、WebView 与 Coil 接入共用页面。 */
@Composable
fun OfficialServicesScreen(
    site: SiteSession,
    manager: SessionManager?,
    onBack: () -> Unit,
    onOpen: (String) -> Unit,
) {
    val context = LocalContext.current
    val vm: OfficialServicesViewModel = viewModel {
        OfficialServicesViewModel(site) { accountId -> DataCache(context, accountId) }
    }
    val accessMode by (manager?.currentAccessMode ?: remember { MutableStateFlow(AccessMode.NORMAL) }).collectAsState()
    OfficialServicesDirectoryScreen(
        vm = vm,
        onBack = onBack,
        onOpen = onOpen,
        offCampus = accessMode == AccessMode.WEBVPN,
        toVpnUrl = WebVpnUtil::toVpnUrl,
        cleartextAllowed = ::platformCleartextAllowed,
        showMessage = ::showBriefMessage,
        renderIcon = { url, colorFilter, modifier, onLoaded ->
            AsyncImage(
                model = url,
                contentDescription = null,
                colorFilter = colorFilter,
                modifier = modifier,
                onState = { onLoaded(it is AsyncImagePainter.State.Success) },
            )
        },
        warmUpKey = manager,
        warmUpSso = { manager?.ensureYwtbWebSso() },
        onWarmUpFailure = { Log.w("OfficialServices", "web SSO warm-up failed: ${it.message}") },
        parseUrl = ::parseAndroidOfficialServiceUrl,
        topBarActions = {
            // 齿轮：直接进移动交大（superapp），宫格之外的入口（专区、临时活动）在这里自己找。
            GlassToolbarActionButton(onClick = { onOpen(SUPERAPP_HOME_URL) }) {
                // 交大齿轮（18 齿，res/drawable/ic_superapp_gear.xml）：用 Icon 才会跟主题变色
                Icon(
                    painter = painterResource(R.drawable.ic_superapp_gear),
                    contentDescription = AppStrings.current.officialOpenInBrowserDesc,
                    modifier = Modifier.size(22.dp),
                )
            }
        },
    )
}

internal fun formatUses(n: Int): String = formatOfficialServiceUses(n)
