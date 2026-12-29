package com.xjtu.toolbox.main

import android.content.ComponentName
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.OpenInNew
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalWindowInfo
import com.xjtu.toolbox.browser.launchExternalBrowser
import com.xjtu.toolbox.platform.showBriefMessage
import io.github.dzhz.ui.page.BottomDock
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import com.xjtu.toolbox.app.l10n.AppStrings

/**
 * 外部浏览器登录重定向回弹触发熔断后的底部回跳提示条（#1275 方案 A）。
 *
 * 只展示目标浏览器名称与规范化域名（绝不展示路径、参数或一次性 `ticket`），
 * 点击后不重新建立外放租约、直接原样显式回跳原浏览器；支持 × 关闭、横滑关闭与超时自动收起。
 */
@Stable
internal object ExternalBrowserReturnBar {
    internal data class Pending(
        val url: String,
        val component: ComponentName,
        val browserLabel: String,
        val host: String,
    )

    var pending by mutableStateOf<Pending?>(null)
        private set

    var serial by mutableIntStateOf(0)
        private set

    fun show(url: String, component: ComponentName, browserLabel: String) {
        val host = url.toHttpUrlOrNull()?.host.orEmpty()
        pending = Pending(url = url, component = component, browserLabel = browserLabel, host = host)
        serial++
    }

    fun clear() {
        pending = null
        serial++
    }
}

internal const val EXTERNAL_BROWSER_RETURN_BAR_MS = 12_000L

@Composable
internal fun ExternalBrowserReturnBarHost(window: Any? = LocalWindowInfo.current) {
    if (!LocalWindowInfo.current.isWindowFocused) return
    val item = ExternalBrowserReturnBar.pending ?: return
    val displaySerial = ExternalBrowserReturnBar.serial
    val context = LocalContext.current
    val labelText = if (item.host.isNotBlank()) {
        AppStrings.current.mainBrowserReturnHost(item.browserLabel, item.host)
    } else {
        AppStrings.current.mainBrowserReturn(item.browserLabel)
    }
    BottomActionPillBar(
        displayKey = displaySerial,
        durationMs = EXTERNAL_BROWSER_RETURN_BAR_MS,
        dockTopPx = BottomDock.topIn(window),
        leadingIcon = Icons.AutoMirrored.Filled.OpenInNew,
        text = labelText,
        actionDescription = labelText,
        closeDescription = RETURN_BAR_CLOSE_DESC,
        showChevron = false,
        onAction = {
            ExternalBrowserReturnBar.clear()
            if (!launchExternalBrowser(context, item.url, item.component, recordLease = false, newTask = true)) {
                showBriefMessage(AppStrings.current.mainNoBrowser)
            }
        },
        onDismissed = {
            if (ExternalBrowserReturnBar.serial == displaySerial) ExternalBrowserReturnBar.clear()
        },
    )
}

internal val RETURN_BAR_CLOSE_DESC: String get() = AppStrings.current.mainReturnBarCloseDesc
