package com.xjtu.toolbox.plugin

import android.content.Context
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalContext
import com.xjtu.toolbox.home.AppService

/**
 * 插件页在首页目录里的那一份（见 `HomeHost.extraServices`）。
 *
 * 只收**启用且没坏**的插件：
 * - dex 插件的每个页面都进目录，除非清单里写了 `"shortcut": false`；
 * - web 插件只有一个网页，它天然就是公开页。
 *
 * 标题：**主标题是页面自己的标题，副标题是插件名**——首页卡片的大字取主标题
 * （见 `HomeServiceRow.heroIsTitle`），所以一格上看到的是「文字与样式」，小字才是「插件模板」。
 */
/** Android 宿主当前未接入 JS 运行时页提供方，暂不在首页/搜索展示不可打开的 JS 插件入口。 */
internal fun androidSupportsHomeEntry(manifest: PluginManifest): Boolean = !manifest.isJs

@Composable
internal fun rememberPluginServices(): List<AppService> {
    val context = LocalContext.current
    val manager = remember(context) { PluginManager.get(context) }
    // 首页 / 搜索第一次进入时注册表可能还没读过（插件列表页没打开过）
    LaunchedEffect(manager) { runCatching { manager.refresh() } }
    // 组合期读这两个快照状态：装、卸、启用、停用都会让首页目录跟着重算
    val records = manager.records
    val broken = manager.brokenIds
    return remember(records, broken) { pluginServices(records, broken, ::androidSupportsHomeEntry) }
}

/** 组合之外的一次性取法（插件页右上角那个加号按钮用）。 */
internal fun pluginServicesNow(context: Context): List<AppService> {
    val manager = PluginManager.get(context)
    return pluginServices(manager.records, manager.brokenIds, ::androidSupportsHomeEntry)
}
