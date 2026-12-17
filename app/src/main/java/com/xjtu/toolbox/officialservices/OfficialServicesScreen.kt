package com.xjtu.toolbox.officialservices

import android.util.Log
import android.widget.Toast
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.viewmodel.compose.viewModel
import coil3.compose.AsyncImage
import coil3.compose.AsyncImagePainter
import com.xjtu.toolbox.auth.AccessMode
import com.xjtu.toolbox.auth.SessionManager
import com.xjtu.toolbox.auth.SiteSession
import com.xjtu.toolbox.auth.ensureYwtbWebSso
import com.xjtu.toolbox.data.DataCache
import com.xjtu.toolbox.webvpn.WebVpnUtil
import kotlinx.coroutines.flow.MutableStateFlow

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
        showMessage = { Toast.makeText(context, it, Toast.LENGTH_SHORT).show() },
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
    )
}

internal fun formatUses(n: Int): String = formatOfficialServiceUses(n)
