package com.xjtu.toolbox.plugin

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonObject

val PLUGIN_ID_PATTERN = Regex("^[a-z][a-z0-9_.]{1,31}$")

const val WEB_UI_SPORTS_RUN = "sports-run"

/**
 * 插件包的清单 `dzhz.plugin.json`（包里根目录那份）。
 *
 * 字段只增不改；改语义要升 [manifestVersion]。
 * [files] 是包里全部可供宿主读取的文件，每一条都带 sha256 和大小，
 * 安装时逐条核对——没声明的条目宿主不读也不解压。
 */
@Serializable
data class PluginPackageManifest(
    val manifestVersion: Int = 1,
    val id: String,
    val name: String,
    /** 一句话简介，列表页最多两行。 */
    val summary: String = "",
    val version: String = "",
    val versionCode: Int,
    val minAppVersionCode: Int = 0,
    val author: PluginAuthor = PluginAuthor(),
    /** 作者头像在包内的路径（可选）；没有就用名字首字画个圆形占位。 */
    val authorAvatar: String = "",
    val projectUrl: String = "",
    /** 插件图标在包内的路径（可选）。 */
    val icon: String = "",
    /** `dex` / `js` / `web` / `web-ui` / `declarative`。 */
    val type: String = "dex",
    /** dex 插件的插件 API 版本，必须等于宿主支持的版本。 */
    val apiVersion: Int = 0,
    val dex: PluginDexPart? = null,
    val web: PluginWebPart? = null,
    val webUi: PluginWebUiPart? = null,
    /** 插件要借宿主身份访问的统一认证站点（#631），经 [PluginContext.siteRequest] 使用。 */
    val casSites: List<PluginCasSite> = emptyList(),
    val files: List<PluginFileEntry> = emptyList(),
    /** 签名公钥（ECDSA P-256，SPKI DER 的 Base64）。 */
    val pubkey: String = "",
    val js: PluginJsPart? = null,
    val declarative: PluginDeclarativePart? = null,
    val requiredCapabilities: List<String> = emptyList(),
    val optionalCapabilities: List<String> = emptyList(),
    val httpDomains: List<String> = emptyList(),
)

@Serializable
data class PluginAuthor(
    val name: String = "",
    val url: String = "",
)

/** dex 插件：包里带一个 APK，宿主用 DexClassLoader 加载其中的入口类。 */
@Serializable
data class PluginDexPart(
    /** APK 在包内的路径，必须是 [PluginPackageManifest.files] 里声明过的条目。 */
    val apk: String,
    val entryClass: String,
    val pages: List<PluginPageManifest> = emptyList(),
    val tools: List<PluginToolManifest> = emptyList(),
    val readerAssistant: PluginReaderAssistant? = null,
    val readerAnnotations: PluginReaderAnnotations? = null,
)

@Serializable
data class PluginJsPart(
    val entry: String = "plugin.mjs",
    val runtime: String = "js-v1",
    val pages: List<PluginPageManifest> = emptyList(),
    val tools: List<PluginToolManifest> = emptyList(),
    val readerAssistant: PluginReaderAssistant? = null,
    val readerAnnotations: PluginReaderAnnotations? = null,
)

@Serializable
data class PluginDeclarativePart(
    val readerAssistant: PluginReaderAssistant? = null,
    val readerAnnotations: PluginReaderAnnotations? = null,
)

@Serializable
data class PluginReaderAnnotations(
    val ink: List<PluginReaderColor>,
    val highlighter: List<PluginReaderColor>,
    val inkWidths: PluginReaderWidths? = null,
    val highlighterWidths: PluginReaderWidths? = null,
)

@Serializable
data class PluginReaderColor(val label: String, val rgb: String)

@Serializable
data class PluginReaderWidths(val minPercent: Int, val maxPercent: Int, val defaultPercent: Int)

/** 教材阅读器入口。宿主在用户点击后准备单页图及可编辑的小岱草稿。 */
@Serializable
data class PluginReaderAssistant(
    val actionLabel: String = "问小岱",
    val presentation: PluginReaderPresentation = PluginReaderPresentation.SidebarOnWide,
    val prompt: String = "请讲解教材的{page}，概括主要内容，解释难懂的概念。看不清的部分请指出。",
)

@Serializable
enum class PluginReaderPresentation {
    @SerialName("sidebar_on_wide") SidebarOnWide,
    @SerialName("agent_panel") AgentPanel,
}

/** web 插件：宿主用内置浏览器打开 [startUrl]，只允许 [origins] 里的站点。 */
@Serializable
data class PluginWebPart(
    val startUrl: String,
    /** 形如 `https://ehall.xjtu.edu.cn`，只有 scheme + host，不带路径。 */
    val origins: List<String> = emptyList(),
    val allowSubdomains: Boolean = false,
    /** 宿主能给网页的能力，目前只认 `theme`。 */
    val capabilities: List<String> = emptyList(),
    /**
     * 关联的统一认证站点，引用顶层 [PluginPackageManifest.casSites] 的 `id`（#631）。
     * 打开页面前宿主先替用户完成登录，再把会话 cookie 同步给 WebView（仅直连模式）。
     */
    val casSites: List<String> = emptyList(),
    /**
     * WebVPN 策略，四个取值：
     * - `required`：必须走 VPN，用户不能关；
     * - `optional_on`：可选，默认开；
     * - `optional_off`：可选，默认关；
     * - `off`：必须直连，用户不能开。
     */
    val vpn: String = "off",
)

/** 本地签名脚本，只能扩展宿主明确开放的学校页面。 */
@Serializable
data class PluginWebUiPart(
    val target: String,
    val script: String,
)

/**
 * 插件声明的统一认证站点（#631）。宿主为每个声明维护一个 [com.xjtu.toolbox.auth.CasSiteSession]，
 * 插件经 `PluginContext.siteRequest(siteId, …)` 借用会话发请求；cookie 不对插件开放。
 */
@Serializable
data class PluginCasSite(
    /** 站点标识；`siteRequest` 的 `siteId`。插件内唯一。 */
    val id: String,
    /** 入口地址：宿主从这里跟完 CAS 跳转落到本站，即算登录成功。 */
    val entryUrl: String,
    /** 请求允许落在这上面的域名（小写主机名）。空 = 只允许入口地址的主机。 */
    val domains: List<String> = emptyList(),
    /** 域名是否必须经 WebVPN 才可达（校外直连不通就填 true，跟随全局校内外判定）。 */
    val mustUseWebVpn: Boolean = true,
)

@Serializable
data class PluginFileEntry(
    val path: String,
    val sha256: String,
    val size: Long,
)

@Serializable
data class PluginPageManifest(
    val id: String,
    val title: String = "",
    /**
     * 侧栏目录里的一级分组名。同样的名字归到一组；空串表示这是个顶级条目，不挂在任何分类下。
     * 宿主按页面顺序生成目录，一级分组可折叠。
     */
    val group: String = "",
    /**
     * 图标名：宿主图标白名单里的语义名（`calendar`、`grade`、`book` …，见 `HomeIcons.semantic`）。
     * 空 = 按插件类型给默认图标（dex 拼图 / web 地球）；认不出来也退回默认，不报错。
     */
    val icon: String = "",
    /** 图标颜色 `#RRGGBB`。空 = 按类型给默认色（dex 橙 / web 蓝，与列表里的类型徽章同色）。 */
    val iconColor: String = "",
    /**
     * 能不能放到首页当快捷方式（默认能）。
     *
     * 关掉之后：管理页那一页的「加到主页」按钮不出现，首页编辑态的添加面板里也没有它。
     * 「关于」「设置」这种页可以关掉。
     */
    val shortcut: Boolean = true,
)

@Serializable
data class PluginToolManifest(
    val name: String,
    val definition: JsonObject,
)

@Serializable
data class PluginRegistryFile(
    // 显式空列表是合法值；缺失字段绝不能触发归档清理。
    @kotlinx.serialization.Required
    val plugins: List<PluginRecord> = emptyList(),
)

/**
 * 已安装插件的一条记录。
 *
 * 包内容落在 `filesDir/plugins/<root>/` 里（只读），[manifest] 是安装时从包里读出的副本，
 * 加载时不再重新解析清单。[signerSha256] 是 TOFU 记下的签名者指纹：公钥 SPKI 的 sha256，
 * 更新时必须一致。
 */
@Serializable
data class PluginRecord(
    val id: String,
    val versionCode: Int,
    val versionName: String,
    /** 相对 `filesDir/plugins` 的包目录，例如 `top.dzhz.plugin.sample/4`。 */
    val root: String = "",
    /** dex 插件 APK 相对包目录的路径；web 插件为空串。 */
    val apk: String = "",
    /** 公钥 SPKI 的 sha256，十六进制小写。 */
    @SerialName("signerSha256") val signerSha256: String = "",
    val enabled: Boolean = true,
    val toolsEnabled: Boolean = false,
    /** 总开关开着时，用户单独关掉的工具名。 */
    val disabledTools: List<String> = emptyList(),
    /** web 插件的 WebVPN 用户选择；null = 跟清单默认值。 */
    val vpnOverride: Boolean? = null,
    val installedAt: Long = 0L,
    @SerialName("manifest") val manifest: PluginManifest,
    val grantedCapabilities: List<String> = emptyList(),
    val deniedCapabilities: List<String> = emptyList(),
    val updateSource: String = "",
)

/**
 * 运行时形态：由 [PluginPackageManifest] 拍平，界面和工具那几层只认这个，
 * 不去关心包里是 dex 还是 web。
 */
@Serializable
data class PluginManifest(
    val apiVersion: Int = 0,
    val id: String,
    val name: String,
    val summary: String = "",
    /** `dex` / `js` / `web` / `web-ui` / `declarative`。 */
    val type: String = "dex",
    val author: String = "",
    val authorUrl: String = "",
    val authorAvatar: String = "",
    val projectUrl: String = "",
    val version: String = "",
    val versionCode: Int,
    val minAppVersionCode: Int = 0,
    val entryClass: String = "",
    val pages: List<PluginPageManifest> = emptyList(),
    val tools: List<PluginToolManifest> = emptyList(),
    /** dex 插件 APK 在包目录里的相对路径；web 插件为空。 */
    val dexApk: String = "",
    /** web 插件的起始地址；dex 插件为空。 */
    val webStartUrl: String = "",
    /** web 插件允许停留的站点（scheme + host）。 */
    val webOrigins: List<String> = emptyList(),
    val webAllowSubdomains: Boolean = false,
    /** web 插件的 WebVPN 策略原值（见 [PluginWebPart.vpn]）。 */
    val webVpn: String = "off",
    val webUiTarget: String = "",
    val webUiScript: PluginFileEntry? = null,
    /** 声明的统一认证站点（#631），dex 与 web 都可有。 */
    val casSites: List<PluginCasSite> = emptyList(),
    /** web 插件关联的统一认证站点 id（引用 [casSites]）。 */
    val webCasSites: List<String> = emptyList(),
    val readerAssistant: PluginReaderAssistant? = null,
    val readerAnnotations: PluginReaderAnnotations? = null,
    val jsEntry: String = "",
    val jsRuntime: String = "",
    val requiredCapabilities: List<String> = emptyList(),
    val optionalCapabilities: List<String> = emptyList(),
    val httpDomains: List<String> = emptyList(),
) {
    val isWeb: Boolean get() = type == "web"
    val isWebUi: Boolean get() = type == "web-ui"
    val isJs: Boolean get() = type == "js"
    val isDeclarative: Boolean get() = type == "declarative"
    val hasCodePages: Boolean get() = (type == "dex" || type == "js") && pages.isNotEmpty()

    fun pageTitle(pageId: String): String =
        pages.firstOrNull { it.id == pageId }?.title?.takeIf { it.isNotBlank() } ?: name
}

/** 这个 web 插件实际要不要走 VPN（用户选择优先，没有就跟清单默认）。 */
fun PluginRecord.webVpnEnabled(): Boolean = when (manifest.webVpn) {
    "required" -> true
    "off" -> false
    "optional_on" -> vpnOverride ?: true
    "optional_off" -> vpnOverride ?: false
    else -> false
}

/** VPN 是插件强制要求的（required / off）：详情页的开关灰掉，不让改。 */
fun PluginRecord.webVpnLocked(): Boolean =
    manifest.webVpn == "required" || manifest.webVpn == "off"

/** 真正挂给小岱的工具数：总开关开着时，去掉被单独关掉的。 */
fun PluginRecord.enabledToolCount(): Int =
    if (!toolsEnabled) 0 else manifest.tools.count { it.name !in disabledTools }

data class PluginWebTarget(val url: String, val origins: List<String>, val allowSubdomains: Boolean)

fun PluginRecord.webTarget(
    gatewayOrigin: String,
    throughGateway: (String) -> String,
    demo: Boolean = false,
): PluginWebTarget {
    require(enabled && manifest.isWeb && manifest.webStartUrl.isNotBlank())
    return if (!demo && webVpnEnabled()) {
        PluginWebTarget(throughGateway(manifest.webStartUrl), listOf(gatewayOrigin), true)
    } else {
        PluginWebTarget(manifest.webStartUrl, manifest.webOrigins, manifest.webAllowSubdomains)
    }
}
