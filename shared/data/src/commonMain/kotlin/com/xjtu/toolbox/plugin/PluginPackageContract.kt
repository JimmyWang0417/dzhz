package com.xjtu.toolbox.plugin

import com.xjtu.toolbox.auth.casUrlOrNull
import com.xjtu.toolbox.auth.casEncodedPath
import com.xjtu.toolbox.util.AppJson
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonObject

/** 包里的清单固定叫这个名字，签名是清单**原始字节**的 `SHA256withECDSA`。 */
const val PACKAGE_MANIFEST_NAME = "dzhz.plugin.json"
const val PACKAGE_SIGNATURE_NAME = "dzhz.plugin.sig"

/** 防御上限：基本够用就好，不追求把每种 zip 炸弹都挡住。 */
const val MAX_PACKAGE_ENTRIES = 64
const val MAX_PACKAGE_BYTES = 32L * 1024 * 1024

const val WEB_UI_SPORTS_RUN = "sports-run"
const val MAX_WEB_UI_SCRIPT_BYTES = 512L * 1024

fun isSafePluginPath(path: String): Boolean {
    if (path.isBlank() || path.length > 200) return false
    if (path.startsWith("/") || path.contains('\\') || path.contains('\u0000')) return false
    return path.split('/').all { it.isNotEmpty() && it != "." && it != ".." }
}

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
    /** `dex` / `web` / `web-ui` / `declarative`。 */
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
    /** `dex` / `web` / `web-ui`。 */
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
) {
    val isWeb: Boolean get() = type == "web"
    val isWebUi: Boolean get() = type == "web-ui"

    fun pageTitle(pageId: String): String =
        pages.firstOrNull { it.id == pageId }?.title?.takeIf { it.isNotBlank() } ?: name
}

val ID_PATTERN = Regex("^[a-z][a-z0-9_.]{1,31}$")
val PAGE_ID_PATTERN = Regex("^[A-Za-z0-9_-]{1,32}$")
val TOOL_NAME_PATTERN = Regex("^[A-Za-z0-9_-]{1,20}$")
val HEX_SHA256_PATTERN = Regex("^[0-9a-f]{64}$")
/** 小写主机名（至少一个点，如 `yjs.xjtu.edu.cn`）。 */
val DOMAIN_PATTERN = Regex("^[a-z0-9]([a-z0-9-]*[a-z0-9])?(\\.[a-z0-9]([a-z0-9-]*[a-z0-9])?)+$")

/** casSites 数量上限（#631）：每个站点一个 CAS 会话，多了登录排队会拖累全局。 */
const val CAS_SITE_MAX = 4
/** 每个 casSite 的域名白名单上限。 */
const val CAS_SITE_DOMAIN_MAX = 8

/**
 * 把包里那份清单拍成运行时形态。两套字段之间的一致性由 [validatePackageManifest] 保证。
 */
fun PluginPackageManifest.toRuntimeManifest(): PluginManifest = when (type) {
    "dex" -> {
        val part = requireNotNull(dex) { "type 是 dex，但没有 dex 段" }
        PluginManifest(
            apiVersion = apiVersion,
            id = id,
            name = name,
            summary = summary,
            type = "dex",
            author = author.name,
            authorUrl = author.url,
            authorAvatar = authorAvatar,
            projectUrl = projectUrl,
            version = version,
            versionCode = versionCode,
            minAppVersionCode = minAppVersionCode,
            entryClass = part.entryClass,
            pages = part.pages,
            tools = part.tools,
            dexApk = part.apk,
            casSites = casSites,
            readerAssistant = part.readerAssistant,
            readerAnnotations = part.readerAnnotations,
        )
    }
    "web" -> {
        val part = requireNotNull(web) { "type 是 web，但没有 web 段" }
        PluginManifest(
            id = id,
            name = name,
            summary = summary,
            type = "web",
            author = author.name,
            authorUrl = author.url,
            authorAvatar = authorAvatar,
            projectUrl = projectUrl,
            version = version,
            versionCode = versionCode,
            minAppVersionCode = minAppVersionCode,
            webStartUrl = part.startUrl,
            webOrigins = part.origins,
            webAllowSubdomains = part.allowSubdomains,
            webVpn = part.vpn,
            casSites = casSites,
            webCasSites = part.casSites,
        )
    }
    "web-ui" -> {
        val part = requireNotNull(webUi) { "type 是 web-ui，但没有 webUi 段" }
        PluginManifest(
            id = id, name = name, summary = summary, type = type,
            author = author.name, authorUrl = author.url, authorAvatar = authorAvatar,
            projectUrl = projectUrl, version = version, versionCode = versionCode,
            minAppVersionCode = minAppVersionCode,
            webUiTarget = part.target,
            webUiScript = files.single { it.path == part.script },
        )
    }
    "declarative" -> throw IllegalArgumentException("声明式插件当前版本还不支持")
    else -> throw IllegalArgumentException("未知的插件类型：$type")
}

/** 解析清单 JSON；签名和文件校验在 [PluginPackages] 里。 */
fun parsePackageManifest(jsonBytes: ByteArray): PluginPackageManifest {
    val text = jsonBytes.decodeToString()
    return runCatching {
        AppJson.decodeFromString(PluginPackageManifest.serializer(), text)
    }.getOrElse { throw IllegalArgumentException("dzhz.plugin.json 解析失败：${it.message}") }
}

private fun pluginApiVersionError(apiVersion: Int, supportedApi: Int): String? =
    if (apiVersion == supportedApi) null
    else "插件 API 版本 $apiVersion 与宿主支持的版本 ${supportedApi} 不兼容"

fun PluginManifest.apiVersionError(supportedApi: Int): String? =
    if (isWeb || isWebUi) null else pluginApiVersionError(apiVersion, supportedApi)

/**
 * 清单要求的最低宿主版本高于当前宿主时的错误。
 *
 * 安装时会拦一次，但宿主回滚到旧版本后包还留在设备上——加载前必须再核一次，
 * 否则插件调只存在于新宿主的 API 时会在链接期炸掉，而不是给出可降级的错误。
 */
fun PluginManifest.hostVersionError(hostVersion: Int): String? =
    if (minAppVersionCode > hostVersion) {
        "这个插件要求 App 版本 $minAppVersionCode+，当前 ${hostVersion}"
    } else {
        null
    }

/** 元数据那一层的规则：不管 dex 还是 web 都要过。 */
fun validatePackageManifest(manifest: PluginPackageManifest, supportedApi: Int) {
    require(manifest.manifestVersion == 1) {
        "清单格式版本 ${manifest.manifestVersion} 不认识（当前支持 1）"
    }
    require(ID_PATTERN.matches(manifest.id)) {
        "插件 id 不合法（小写字母、数字、_、.，2–32 位）：${manifest.id}"
    }
    require(manifest.name.length in 1..14) {
        "插件名要 1–14 个字（详情页顶栏放不下更长的）：${manifest.name}"
    }
    require(manifest.versionCode > 0) { "versionCode 必须大于 0" }
    require(manifest.pubkey.isNotBlank()) { "清单里没有公钥 pubkey" }
    // web 插件可以一个文件都不带（只声明一个网址）
    require(manifest.files.isNotEmpty() || manifest.type == "web") { "files 不能为空" }

    manifest.files.forEach { file ->
        require(isSafePluginPath(file.path)) { "包内路径不合法：${file.path}" }
        require(HEX_SHA256_PATTERN.matches(file.sha256)) {
            "files[].sha256 不是 64 位小写十六进制：${file.path}"
        }
        require(file.size >= 0) { "files[].size 不能是负数：${file.path}" }
    }
    require(manifest.files.map { it.path }.toSet().size == manifest.files.size) { "files 里有重复路径" }
    manifest.files.forEach { file ->
        require(!file.path.equals(PACKAGE_MANIFEST_NAME, ignoreCase = true)) {
            "files 里不该声明清单本身"
        }
        require(!file.path.equals(PACKAGE_SIGNATURE_NAME, ignoreCase = true)) {
            "files 里不该声明签名文件"
        }
    }

    // casSites（#631）：dex / web 通用
    require(manifest.casSites.size <= CAS_SITE_MAX) { "casSites 最多 $CAS_SITE_MAX 个" }
    require(manifest.casSites.map { it.id }.toSet().size == manifest.casSites.size) { "casSites[].id 有重复" }
    manifest.casSites.forEach { site ->
        require(PAGE_ID_PATTERN.matches(site.id)) { "casSites[].id 不合法（字母、数字、_、-，1–32 位）：${site.id}" }
        require(site.entryUrl.startsWith("https://")) { "casSites[].entryUrl 必须是 https 地址：${site.id}" }
        val entry = casUrlOrNull(site.entryUrl)
        require(entry != null) { "casSites[].entryUrl 不合法：${site.id}" }
        require(entry.casEncodedPath == "/") {
            "casSites[].entryUrl 不带路径（站点入口，不是接口）：${site.id}"
        }
        require(site.domains.size <= CAS_SITE_DOMAIN_MAX) {
            "casSites[].domains 最多 $CAS_SITE_DOMAIN_MAX 个：${site.id}"
        }
        require(site.domains.toSet().size == site.domains.size) { "casSites[].domains 有重复：${site.id}" }
        site.domains.forEach { domain ->
            require(DOMAIN_PATTERN.matches(domain)) {
                "casSites[].domains 只能是小写主机名：$domain"
            }
        }
    }

    when (manifest.type) {
        "dex" -> {
            val error = pluginApiVersionError(manifest.apiVersion, supportedApi)
            require(error == null) { error.orEmpty() }
            val part = requireNotNull(manifest.dex) { "type 是 dex，但没有 dex 段" }
            require(part.apk.isNotBlank()) { "dex.apk 不能为空" }
            require(isSafePluginPath(part.apk)) { "dex.apk 路径不合法：${part.apk}" }
            require(manifest.files.any { it.path == part.apk }) {
                "dex.apk 没有在 files 里声明：${part.apk}"
            }
            require(part.entryClass.isNotBlank()) { "entryClass 不能为空" }
            part.readerAssistant?.let { reader ->
                require(reader.actionLabel.isNotBlank() && reader.actionLabel.length <= 24 &&
                    reader.actionLabel.none { it.isISOControl() }) {
                    "dex.readerAssistant.actionLabel 必须是 1–24 个单行字符"
                }
                require(reader.prompt.isNotBlank() && reader.prompt.length <= 1000) {
                    "dex.readerAssistant.prompt 必须是 1–1000 个字符"
                }
            }
            part.readerAnnotations?.let { reader ->
                listOf(reader.ink, reader.highlighter).forEach { colors ->
                    require(colors.size in 1..16 && colors.map { it.rgb.lowercase() }.distinct().size == colors.size) {
                        "dex.readerAnnotations 每个工具须有 1–16 种不同颜色"
                    }
                    require(colors.all {
                        it.label.isNotBlank() && it.label.length <= 12 && it.label.none { char -> char.isISOControl() } &&
                            Regex("#[0-9a-fA-F]{6}").matches(it.rgb)
                    }) { "dex.readerAnnotations 颜色须有简短标签及 #RRGGBB 色值" }
                }
                require(manifest.minAppVersionCode >= 107 || (reader.ink.size <= 6 && reader.highlighter.size <= 6)) {
                    "dex.readerAnnotations 每个工具声明超过 6 种颜色时，minAppVersionCode 须至少为 107"
                }
                val widthSets = listOfNotNull(reader.inkWidths, reader.highlighterWidths)
                require(widthSets.isEmpty() || manifest.minAppVersionCode >= 107) {
                    "dex.readerAnnotations 笔宽需声明 minAppVersionCode 至少为 107"
                }
                widthSets.forEach { widths ->
                    val allowed = com.xjtu.toolbox.jiaocai1.JIAOCAI_STROKE_WIDTH_RANGE
                    require(widths.minPercent.toFloat() in allowed && widths.maxPercent.toFloat() in allowed &&
                        widths.minPercent < widths.maxPercent && widths.defaultPercent in widths.minPercent..widths.maxPercent
                    ) { "dex.readerAnnotations 笔宽上下限须在 20–300% 内，默认值须在范围内" }
                }
            }
            require(part.pages.isNotEmpty() || part.tools.isNotEmpty()) {
                "插件至少要有 1 个页面或 1 个工具"
            }
            require(part.pages.size <= 8) { "页面最多 8 个" }
            require(part.tools.size <= 16) { "工具最多 16 个" }
            part.pages.forEach { page ->
                require(PAGE_ID_PATTERN.matches(page.id)) { "页面 id 不合法：${page.id}" }
            }
            require(part.pages.map { it.id }.toSet().size == part.pages.size) { "页面 id 有重复" }
            part.tools.forEach { tool ->
                require(TOOL_NAME_PATTERN.matches(tool.name)) {
                    "工具名不合法（字母、数字、_、-，1–20 位）：${tool.name}"
                }
                val error = tool.definitionError()
                require(error == null) { "工具 ${tool.name}：$error" }
            }
            require(part.tools.map { it.name }.toSet().size == part.tools.size) { "工具名有重复" }
        }
        "web" -> {
            val part = requireNotNull(manifest.web) { "type 是 web，但没有 web 段" }
            require(part.startUrl.startsWith("https://")) { "web.startUrl 必须是 https 地址" }
            require(part.vpn in WEB_VPN_MODES) {
                "web.vpn 只能是 ${WEB_VPN_MODES.joinToString(" / ")}，当前：${part.vpn}"
            }
            part.origins.forEach { origin ->
                require(Regex("^https://[a-z0-9.-]+(:\\d+)?$").matches(origin)) {
                    "web.origins 只能是 https + 域名：$origin"
                }
            }
            part.casSites.forEach { ref ->
                require(manifest.casSites.any { it.id == ref }) {
                    "web.casSites 引用了未声明的站点：$ref"
                }
            }
        }
        "web-ui" -> {
            val part = requireNotNull(manifest.webUi) { "type 是 web-ui，但没有 webUi 段" }
            require(part.target == WEB_UI_SPORTS_RUN) { "不支持的网页界面扩展目标：${part.target}" }
            require(manifest.dex == null && manifest.web == null) { "网页界面扩展不能同时声明 dex 或 web" }
            require(isSafePluginPath(part.script) && part.script.endsWith(".js")) {
                "webUi.script 必须是包内的 .js 文件"
            }
            val script = manifest.files.singleOrNull { it.path == part.script }
            require(script != null && script.size in 1..MAX_WEB_UI_SCRIPT_BYTES) {
                "webUi.script 必须在 files 中声明，且大小为 1–512 KB"
            }
        }
        "declarative" -> Unit
        else -> throw IllegalArgumentException("未知的插件类型：${manifest.type}")
    }

    // 头像/图标如果给了路径，就必须在包里
    listOf(manifest.authorAvatar, manifest.icon).filter { it.isNotBlank() }.forEach { path ->
        require(isSafePluginPath(path)) { "包内路径不合法：$path" }
        require(manifest.files.any { it.path == path }) { "files 里没有声明 $path" }
    }
}

/** `web.vpn` 的合法取值。 */
val WEB_VPN_MODES = setOf("required", "optional_on", "optional_off", "off")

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

/** Validate names before reading either the signed manifest or any of its payload. */
fun validatePluginEntries(names: List<String>) {
    require(names.size <= MAX_PACKAGE_ENTRIES) { "插件包条目过多（上限 $MAX_PACKAGE_ENTRIES）" }
    val seen = mutableSetOf<String>()
    for (name in names) {
        val path = name.removeSuffix("/")
        require(isSafePluginPath(path)) { "包内路径不合法：$name" }
        require(seen.add(path)) { "插件包内路径重复：$path" }
    }
    require(PACKAGE_MANIFEST_NAME in names) { "插件包根目录缺少 $PACKAGE_MANIFEST_NAME" }
    require(PACKAGE_SIGNATURE_NAME in names) { "插件包根目录缺少 $PACKAGE_SIGNATURE_NAME" }
}

/** Only call after verification of the signed manifest and all declared files. */
fun PluginManifest.requireInstallable(hostVersion: Int, signerSha256: String, existing: PluginRecord?) {
    hostVersionError(hostVersion)?.let { throw IllegalArgumentException(it) }
    if (existing == null) return
    require(existing.id == id && existing.signerSha256.isNotBlank() && existing.signerSha256 == signerSha256) {
        "更新必须使用与已安装版本相同的签名密钥"
    }
    require(versionCode > existing.versionCode) {
        "新版本 versionCode 必须大于已装的 ${existing.versionCode}"
    }
}
