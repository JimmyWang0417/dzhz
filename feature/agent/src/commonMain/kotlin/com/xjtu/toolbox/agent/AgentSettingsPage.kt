package com.xjtu.toolbox.agent

import com.xjtu.toolbox.ui.glass.PageScaffold

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import com.xjtu.toolbox.ui.glass.CouiPageTopAppBar
import com.xjtu.toolbox.ui.glass.CouiToolbarActionButton
import com.xjtu.toolbox.ui.glass.couiPageBackdropFor
import com.xjtu.toolbox.ui.glass.glassBarColor
import com.xjtu.toolbox.ui.glass.glassSource
import com.xjtu.toolbox.ui.glass.glassTop
import com.xjtu.toolbox.ui.glass.withoutTop
import com.xjtu.toolbox.ui.glass.rememberCouiTopAppBarScrollBehavior
import top.yukonga.miuix.kmp.basic.Icon
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import top.yukonga.miuix.kmp.theme.MiuixTheme

private const val SETTINGS_TITLE = "小岱设置"

/**
 * 设置 →「小岱」：整页打开，自带「小岱设置」大标题与返回，不依赖聊天状态。
 * 和聊天里那个浮层共用同一份 [ConfigPanel]，配置即改即存。
 */
@Composable
fun AgentSettingsStandalone(
    host: AgentHost,
    onBack: () -> Unit,
    appearanceSection: (@Composable () -> Unit)? = null,
    apiKeySection: (@Composable () -> Unit)? = null,
    memorySection: (@Composable () -> Unit)? = null,
) {
    var config by remember(host, host.accountId) { mutableStateOf(host.loadConfig()) }
    AgentSettingsPage(
        config = config,
        host = host,
        appearanceSection = appearanceSection,
        apiKeySection = apiKeySection,
        memorySection = memorySection,
        onBack = onBack,
        onSave = { config = it },
    )
}

/** 小岱设置二级页：自带大标题顶栏和返回箭头，盖在聊天上面（聊天状态不丢）。 */
@Composable
internal fun AgentSettingsPage(
    config: AgentConfig,
    host: AgentHost,
    onSave: (AgentConfig) -> Unit,
    onBack: () -> Unit,
    appearanceSection: (@Composable () -> Unit)? = null,
    apiKeySection: (@Composable () -> Unit)? = null,
    memorySection: (@Composable () -> Unit)? = null,
) = androidx.compose.runtime.key(host, host.accountId) {
    val scrollBehavior = rememberCouiTopAppBarScrollBehavior()
    PageScaffold(
        title = SETTINGS_TITLE,
        largeTitle = SETTINGS_TITLE,
        // 吃掉整页的点击，免得穿到下面的聊天。这一层原来挂在 AppPageScaffold 的 modifier 上，
        // 迁到 PageScaffold 时丢了：骨架自己不加拦截，只靠 ConfigPanel 的滚动区不够，
        // 顶栏空白处和状态栏那一带的触摸会漏下去点到聊天。
        modifier = Modifier.clickable(remember { MutableInteractionSource() }, indication = null) {},
        navigationIcon = {
            CouiToolbarActionButton(onClick = onBack) {
                Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "返回")
            }
        },
        scrollBehavior = scrollBehavior,
    ) { page ->
        ConfigPanel(
            config = config,
            host = host,
            appearanceSection = appearanceSection,
            apiKeySection = apiKeySection,
            memorySection = memorySection,
            onSave = onSave,
            modifier = Modifier
                .fillMaxSize()
                // 和其他设置页一样：有壁纸时透出壁纸，不自己铺实底（盖在聊天上的那条路径由外面去掉壁纸）
                .background(com.xjtu.toolbox.ui.components.pageBackgroundColor),
            listTopPadding = page.top,
        )
    }
}

/** 聊天浮层和独立设置共用。浏览器端只拿得到宿主的密钥状态，面板没有密钥字段。 */
internal fun AgentHost.savePanelConfig(edit: AgentConfig, current: () -> Boolean): AgentConfig? {
    if (!current()) return null
    saveConfig(edit)
    if (!current()) return null
    val stored = loadConfig()
    if (!current()) return null
    return edit.copy(
        keyConfigured = edit.keyConfigured || stored.keyConfigured,
        searchKeyConfigured = edit.searchKeyConfigured || stored.searchKeyConfigured,
    )
}
