package com.xjtu.toolbox.mobile

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import com.xjtu.toolbox.data.l10n.DataStrings
import com.xjtu.toolbox.nav.AppRoute
import com.xjtu.toolbox.platform.showBriefMessage
import com.xjtu.toolbox.plugin.MarketEntry
import com.xjtu.toolbox.plugin.MarketIndex
import com.xjtu.toolbox.plugin.MarketIndexParser
import com.xjtu.toolbox.plugin.MobilePluginDetailScreen
import com.xjtu.toolbox.plugin.MobilePluginHost
import com.xjtu.toolbox.plugin.MobilePluginsPage
import com.xjtu.toolbox.plugin.PluginCatalog
import com.xjtu.toolbox.plugin.PluginInstallReview
import com.xjtu.toolbox.plugin.PluginManifest
import com.xjtu.toolbox.plugin.PluginPageManifest
import com.xjtu.toolbox.plugin.PluginRecord
import com.xjtu.toolbox.plugin.PluginToolManifest
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.serialization.json.JsonObject

/** 通知首页与搜索重新读取插件清单与站点状态。 */
internal object KtorPluginsSignal {
    private val revision = MutableStateFlow(0)
    val state: StateFlow<Int> = revision.asStateFlow()
    fun changed() = revision.update { it + 1 }
}

/** 创建并绑定当前账号会话的插件宿主；停用、安装或卸载插件时会撤销其缓存站点并通知首页刷新。 */
@Composable
internal fun rememberKtorPlugins(context: KtorPageContext): KtorPluginsHandle {
    val workspace = context.workspace
    val open by rememberUpdatedState(context.open)
    return remember(workspace) {
        workspace.platform.createPlugins(
            navigate = { open(it) },
            onSitesInvalidated = { pluginId ->
                workspace.accounts.unregisterPluginSites(pluginId)
                KtorPluginsSignal.changed()
            },
        )
    }
}

@Composable
private fun rememberManagementHost(context: KtorPageContext): MobilePluginHost {
    val workspace = context.workspace
    return if (workspace.isDemo) remember(workspace) { DemoPluginHost(workspace.scope) }
    else rememberKtorPlugins(context).host
}

@Composable
internal fun KtorPluginsPage(context: KtorPageContext) {
    MobilePluginsPage(
        host = rememberManagementHost(context),
        onBack = context.back,
        settingsAvailable = !context.workspace.isDemo,
        onOpenDetail = { context.open(AppRoute.PluginDetail(it)) },
    )
}

@Composable
internal fun KtorPluginDetailPage(context: KtorPageContext, route: AppRoute.PluginDetail) {
    MobilePluginDetailScreen(
        host = rememberManagementHost(context),
        pluginId = route.pluginId,
        onBack = context.back,
    )
}

/** 演示用静态清单，不持有真实宿主、文件选择器、订阅或安装权限。 */
private class DemoPluginHost(override val work: CoroutineScope) : MobilePluginHost {
    override val records = ktorDemoRecords()
    override val brokenIds = emptySet<String>()
    override val hostVersion = Int.MAX_VALUE
    private val index = MarketIndex(MarketIndexParser.SCHEMA, "", KtorDemoTags, ktorDemoMarket())
    private val unavailable get() = DataStrings.current.ktorDemoUnsupportedAction
    override fun cached(url: String) = index
    override suspend fun load(force: Boolean) = PluginCatalog.Loaded(index)
    override fun unsupportedReason(entry: MarketEntry) = unavailable
    override fun formatCount(value: Long) = value.toString()
    override fun formatDate(value: Long) = ""
    override fun avatar(record: PluginRecord, path: String) = null
    override suspend fun installedSize(record: PluginRecord) = null
    override fun clearTemporaryPackages() = 0
    override fun open(route: AppRoute) = showBriefMessage(unavailable)
    @Composable
    override fun rememberPicker(selected: (suspend () -> PluginInstallReview) -> Unit): () -> Unit =
        { showBriefMessage(unavailable) }

    override suspend fun inspectMarket(entry: MarketEntry): PluginInstallReview = error(unavailable)
    override suspend fun commit(pending: PluginInstallReview): Unit = error(unavailable)
    override fun cancel(pending: PluginInstallReview) = Unit
    override suspend fun refresh() = Unit
    override suspend fun setEnabled(id: String, enabled: Boolean): Unit = error(unavailable)
    override suspend fun setVpnEnabled(id: String, enabled: Boolean): Unit = error(unavailable)
    override suspend fun uninstall(id: String): Unit = error(unavailable)
}

private val KtorDemoTags: List<String> = listOf("课表", "通知", "学习", "生活", "工具") // l10n-ignore

private fun ktorDemoRecord(
    id: String,
    name: String,
    summary: String,
    isWeb: Boolean,
    version: String = "1.0.0",
    versionCode: Int = 1,
    enabled: Boolean = true,
    tools: Int = 0,
    pages: Int = 1,
): PluginRecord = PluginRecord(
    id = id,
    versionCode = versionCode,
    versionName = version,
    apk = "$id/$versionCode.apk",
    root = "$id/1",
    signerSha256 = "0000000000000000000000000000000000000000000000000000000000000000",
    enabled = enabled,
    toolsEnabled = tools > 0,
    installedAt = 0L,
    manifest = PluginManifest(
        apiVersion = 2,
        id = id,
        name = name,
        author = "Hz6826",
        authorUrl = "https://github.com/Hz6826",
        projectUrl = "https://github.com/xjtu-dzhz/dzhz",
        summary = summary,
        type = if (isWeb) "web" else "dex",
        version = version,
        versionCode = versionCode,
        minAppVersionCode = 101,
        entryClass = "$id.Plugin",
        pages = (1..pages).map { PluginPageManifest("page$it", "页面 $it") }, // l10n-ignore
        tools = (1..tools).map { PluginToolManifest("tool$it", JsonObject(emptyMap())) },
    ),
)

private fun ktorDemoRecords(): List<PluginRecord> = listOf(
    ktorDemoRecord(
        id = "top.dzhz.plugin.sample",
        name = "示例插件", // l10n-ignore
        summary = "把课程、考试、成绩、图书馆座位和空教室整理到一页，顺手给小岱加两个只读工具，不碰登录会话也不上传数据", // l10n-ignore
        isWeb = false,
        version = "1.1.1",
        versionCode = 4,
        tools = 2,
    ),
    ktorDemoRecord(
        id = "com.example.library.web",
        name = "图书馆座位预约", // l10n-ignore
        summary = "直接在盒子里打开图书馆的预约页，登录状态跟浏览器分开，不和 App 共享任何东西。", // l10n-ignore
        isWeb = true,
        version = "2.0.3",
        versionCode = 11,
    ),
    ktorDemoRecord(
        id = "com.example.ics.export",
        name = "课表导出 ICS", // l10n-ignore
        summary = "把本学期课表和考试安排导出成标准 ICS，可以导进系统日历、Outlook 或者任何支持订阅的日历应用。", // l10n-ignore
        isWeb = false,
        version = "1.0.0-beta.12",
        versionCode = 7,
        enabled = false,
        pages = 2,
        tools = 1,
    ),
    ktorDemoRecord(
        id = "com.example.card.watch",
        name = "校园卡余额提醒", // l10n-ignore
        summary = "每天早上八点查一次余额，低于 30 块就用通知栏提醒你去充。", // l10n-ignore
        isWeb = true,
        version = "0.9.1",
        versionCode = 3,
    ),
    ktorDemoRecord(
        id = "com.example.pickcourse.radar",
        name = "选课捡漏雷达", // l10n-ignore
        summary = "盯住你指定的几门课，有人退课就立刻在通知栏喊你，还能设置只在白天盯、只在某几周盯。", // l10n-ignore
        isWeb = false,
        version = "3.2.0",
        versionCode = 21,
        tools = 4,
        pages = 3,
    ),
)

private fun ktorDemoMarket(): List<MarketEntry> = listOf(
    MarketEntry(
        id = "com.example.notice.digest",
        name = "通知摘要", // l10n-ignore
        summary = "把一周的校园通知压成五条，睡前推一次。", // l10n-ignore
        isWeb = false,
        version = "1.4.0",
        author = "Hz6826",
        tags = listOf("学习", "通知"), // l10n-ignore
        featured = true,
    ),
    MarketEntry(
        id = "com.example.emptyroom.map",
        name = "空教室地图", // l10n-ignore
        summary = "按楼栋画一张热力图，一眼看出哪层还有空教室。", // l10n-ignore
        isWeb = true,
        version = "0.8.2",
        author = "Xu Guochao",
        tags = listOf("学习", "课表"), // l10n-ignore
        featured = true,
    ),
    MarketEntry(
        id = "com.example.canteen.menu",
        name = "食堂今日菜单", // l10n-ignore
        summary = "四个食堂的菜单和排队提示。", // l10n-ignore
        isWeb = true,
        version = "2.1.0",
        author = "Triangle-GitHub",
        tags = listOf("生活"), // l10n-ignore
        featured = true,
    ),
    MarketEntry(
        id = "com.example.lms.reminder",
        name = "作业截止提醒", // l10n-ignore
        summary = "思源学堂作业截止前一天提醒，已经交过的不吵。", // l10n-ignore
        isWeb = false,
        version = "1.0.3",
        author = "Xu Guochao",
        tags = listOf("学习", "通知"), // l10n-ignore
    ),
    MarketEntry(
        id = "com.example.bus.live",
        name = "校车实时位置", // l10n-ignore
        summary = "校车开到哪了，还有几分钟到站。", // l10n-ignore
        isWeb = true,
        version = "1.2.1",
        author = "Triangle-GitHub",
        tags = listOf("生活"), // l10n-ignore
    ),
)
