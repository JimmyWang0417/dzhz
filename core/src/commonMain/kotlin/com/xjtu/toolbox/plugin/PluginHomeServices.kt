package com.xjtu.toolbox.plugin

import com.xjtu.toolbox.core.l10n.CoreStrings
import com.xjtu.toolbox.home.AppService
import com.xjtu.toolbox.home.ServiceCategory
import com.xjtu.toolbox.l10n.AppLocale
import com.xjtu.toolbox.nav.AppRoute

/** 管理页与代码插件、工具和 Web 插件的运行入口分开。 */
val AppRoute.isPluginManagement: Boolean
    get() = this == AppRoute.Plugins || this is AppRoute.PluginDetail

/** 首页、搜索和添加面板共用的目录。宿主只声明可执行的插件类型。 */
fun pluginServices(
    records: List<PluginRecord>,
    broken: Set<String> = emptySet(),
    supported: (PluginManifest) -> Boolean = { true },
): List<AppService> = records
    .filter { it.enabled && it.id !in broken && supported(it.manifest) }
    .flatMap { record ->
        val manifest = record.manifest
        if (manifest.isWeb) {
            listOf(
                AppService(
                    route = AppRoute.PluginWeb(record.id),
                    title = manifest.name,
                    subtitle = CoreStrings.current.pluginWebSubtitle,
                    category = ServiceCategory.TOOL,
                    aliases = listOf(manifest.name, manifest.summary).filter { it.isNotBlank() },
                    pluginPage = true,
                ),
            )
        } else if (manifest.type == "dex" || manifest.type == "js") {
            manifest.pages.filter { it.shortcut }.map { page -> pluginPageService(record, page) }
        } else emptyList()
    }

/** 一页插件页在目录里的样子（首页、搜索、添加面板、「加到主页」按钮共用一份）。 */
fun pluginPageService(record: PluginRecord, page: PluginPageManifest): AppService {
    val manifest = record.manifest
    return AppService(
        route = AppRoute.Plugin(record.id, page.id),
        title = page.title.ifBlank { manifest.name },
        subtitle = manifest.name,
        category = ServiceCategory.TOOL,
        aliases = listOf(manifest.name, page.title, manifest.summary).filter { it.isNotBlank() },
        pluginPage = true,
        iconName = page.icon,
        colorHex = page.iconColor,
    )
}

@androidx.compose.runtime.Composable
fun MobilePluginHost.homeServices(): List<AppService> {
    androidx.compose.runtime.LaunchedEffect(this) { refresh() }
    val language = AppLocale.current
    return androidx.compose.runtime.remember(this, records, brokenIds, language) {
        pluginServices(records, brokenIds, ::supportsHomeEntry)
    }
}
