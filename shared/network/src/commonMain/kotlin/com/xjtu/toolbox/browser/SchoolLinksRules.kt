package com.xjtu.toolbox.browser

import com.xjtu.toolbox.network.l10n.NetworkStrings
import com.xjtu.toolbox.nav.AppRoute
import com.xjtu.toolbox.util.decodeUrlComponentOrNull
import com.xjtu.toolbox.util.encodeUrlComponent
import io.ktor.http.Url
import io.ktor.http.parseUrl

/** 学校根域名。子域（jwxt、ywtb、library……）都挂在它下面。 */
const val SCHOOL_ROOT = "xjtu.edu.cn"

/**
 * 体育场馆系统部署在独立 IP 上，不在 `xjtu.edu.cn` 下（见 VenueLogin.BASE_URL）。
 * 场馆预订页自己发起的「先过统一认证、再落到支付页」是应用内受控流程，白名单单独放行这一台主机。
 */
const val VENUE_BROWSER_HOST = "202.117.17.144"

/** Exact 16 school whitelist hosts shared across Android and HarmonyOS browser cookie sync. */
val SCHOOL_COOKIE_HOSTS: List<String> = listOf(
    "login.xjtu.edu.cn", "cas.xjtu.edu.cn", "org.xjtu.edu.cn",
    "jwxt.xjtu.edu.cn", "ywtb.xjtu.edu.cn",
    "kq.xjtu.edu.cn", "bk-kq.xjtu.edu.cn", "yjs-kq.xjtu.edu.cn",
    "ncard.xjtu.edu.cn", "rg.lib.xjtu.edu.cn", "jwapp.xjtu.edu.cn",
    "lg.xjtu.edu.cn", "lms-new.xjtu.edu.cn", "lms-h5.xjtu.edu.cn", "webvpn.xjtu.edu.cn",
    "identity1.xjtu.edu.cn",
)

/** CAS hosts export only TGC; domain-wide xjtu.edu.cn and non-CAS cookies pass. */
fun keepOutOfWebView(name: String, domain: String?, host: String): Boolean {
    val effectiveDomain = domain?.trim()?.removePrefix(".")?.lowercase()?.takeIf { it.isNotEmpty() }
        ?: host.trim().lowercase().removeSuffix(".")
    return (effectiveDomain == "login.xjtu.edu.cn" || effectiveDomain == "cas.xjtu.edu.cn") && name != "TGC"
}

/** 经严格校验与规范化后的 HTTP(S) URL 视图，用于替代 `okhttp3.HttpUrl` 实现跨平台规则判定。 */
internal data class ParsedHttpUrl(
    val scheme: String,
    val host: String,
    val encodedPath: String,
    /** 原始查询串（不含 `?`）；没有为 null。 */
    val encodedQuery: String?,
    val canonical: String,
    val upgradedHttps: String,
)

/** 开头是别的带 `://` 的协议（ftp://、xjtu://、file://…）：不能当成省了协议的主机名去补 https。 */
private val OTHER_SCHEME_PREFIX = Regex("^[a-zA-Z][a-zA-Z0-9+.-]*://")

/**
 * 解析并规范化 HTTP(S) 链接；不合法时返回 null。
 *
 * 与 `okhttp3.HttpUrl` 对齐并显式兜住关键边界：
 * - 仅接受 `http` / `https`（大小写不敏感）；
 * - 拒绝控制字符、authority 中的反斜杠 `\` 与 userinfo（含空 `@`）；
 * - 将 authority 中的 `。` `．` `｡` 规范化为 `.`，主机统一小写；
 * - 主机只认 ASCII 域名（[isPlainHost]）：`教务：jwxt.xjtu.edu.cn`、`evil.com／.xjtu.edu.cn` 不能凭后缀混过白名单；
 * - 校验端口范围 `1..65535`（空端口按默认端口处理）；
 * - 路径、查询串、锚点不参与合法性判断：老系统的 `%u4e2d`、`100%` 这类不完整转义照样放行；
 * - 规范化时只给空白、引号、尖括号和非 ASCII 字符补上转义，已有的转义不动，并省略默认端口。
 */
internal fun parseSchoolHttpUrl(raw: String): ParsedHttpUrl? {
    val (scheme, afterScheme) = splitHttpScheme(raw) ?: return null
    val (authority, tail) = splitAuthorityAndTail(afterScheme) ?: return null
    val normalizedAuthority = authority.replace(IDEOGRAPHIC_DOTS, ".")
    val (rawHost, port) = parseHostAndPort(normalizedAuthority) ?: return null
    if (!rawHost.startsWith('[') && !isPlainHost(rawHost)) return null
    // 只把主机交给 Ktor：它遇到不完整的 % 转义会判整条链接无效
    val host = parseValidatedKtorUrl("$scheme://$normalizedAuthority/")?.host?.lowercase() ?: return null
    if (host.isEmpty()) return null
    val formattedHost = if (rawHost.startsWith('[') && !host.startsWith('[')) "[$host]" else host
    val (canonical, upgradedHttps) = buildCanonicalUrls(scheme, formattedHost, port, tail)
    val beforeFragment = tail.substringBefore('#')
    return ParsedHttpUrl(
        scheme = scheme,
        host = host,
        encodedPath = beforeFragment.substringBefore('?').ifEmpty { "/" },
        encodedQuery = beforeFragment.substringAfter('?', "").ifEmpty { null },
        canonical = canonical,
        upgradedHttps = upgradedHttps,
    )
}

/** 浏览器会当成 `.` 的几种句点。 */
private val IDEOGRAPHIC_DOTS = Regex("[\u3002\uFF0E\uFF61]")

/** 普通 ASCII 域名：每段非空，只含字母、数字、`-`、`_`；容忍末尾一个根点。 */
private fun isPlainHost(host: String): Boolean = host.removeSuffix(".").split('.').all { label ->
    label.isNotEmpty() && label.all { it in 'a'..'z' || it in 'A'..'Z' || it in '0'..'9' || it == '-' || it == '_' }
}

/** 校验不含控制字符，并拆分 `http`/`https` 协议头与剩余部分。 */
private fun splitHttpScheme(raw: String): Pair<String, String>? {
    if (raw.isEmpty() || raw.any { it.code < 0x20 || it.code == 0x7F }) return null
    val schemeEnd = raw.indexOf("://")
    if (schemeEnd <= 0) return null
    val scheme = raw.substring(0, schemeEnd).lowercase()
    if (scheme != "http" && scheme != "https") return null
    return scheme to raw.substring(schemeEnd + 3)
}

/** 调用 Ktor `parseUrl` 并复核协议与 userinfo 为空。 */
private fun parseValidatedKtorUrl(candidate: String): Url? {
    val url = parseUrl(candidate) ?: return null
    if (url.protocol.name != "http" && url.protocol.name != "https") return null
    if (url.user != null || url.password != null) return null
    return url
}

/** 拆出 authority 与后续 path/query/fragment，并拒绝反斜杠与 userinfo。 */
private fun splitAuthorityAndTail(afterScheme: String): Pair<String, String>? {
    val tailStart = afterScheme.indexOfFirst { it == '/' || it == '?' || it == '#' || it == '\\' }
    if (tailStart >= 0 && afterScheme[tailStart] == '\\') return null
    val authority = if (tailStart < 0) afterScheme else afterScheme.substring(0, tailStart)
    val tail = if (tailStart < 0) "" else afterScheme.substring(tailStart)
    if (authority.isEmpty() || '@' in authority || '\\' in authority) return null
    return authority to tail
}

/** 解析主机与可选端口（支持 IPv6 方括号字面量）。 */
private fun parseHostAndPort(authority: String): Pair<String, Int?>? {
    if (authority.startsWith('[')) {
        val close = authority.indexOf(']')
        if (close <= 1) return null
        val host = authority.substring(0, close + 1)
        val rest = authority.substring(close + 1)
        if (rest.isEmpty()) return host to null
        if (!rest.startsWith(':')) return null
        val port = parsePort(rest.substring(1)) ?: return null
        return host to port.takeIf { it > 0 }
    }
    val colon = authority.indexOf(':')
    if (colon < 0) return authority to null
    if (authority.indexOf(':', colon + 1) >= 0) return null
    val port = parsePort(authority.substring(colon + 1)) ?: return null
    return authority.substring(0, colon) to port.takeIf { it > 0 }
}

/** 校验端口字符串：空串返回 0（表示未显式指定），其余必须是 `1..65535` 的纯数字。 */
private fun parsePort(raw: String): Int? {
    if (raw.isEmpty()) return 0
    if (!raw.all { it in '0'..'9' }) return null
    return raw.toIntOrNull()?.takeIf { it in 1..65535 }
}

/** 组装规范化 URL 与 `https` 升级 URL。 */
private fun buildCanonicalUrls(scheme: String, host: String, port: Int?, tail: String): Pair<String, String> {
    val pathTail = normalizePathTail(tail)
    val canonicalPort = formatPort(port, dropHttpDefault = scheme == "http", dropHttpsDefault = scheme == "https")
    val httpsPort = formatPort(port, dropHttpDefault = scheme == "http", dropHttpsDefault = true)
    return "$scheme://$host$canonicalPort$pathTail" to "https://$host$httpsPort$pathTail"
}

/** 锚点之前要转义的字符：空格、引号、尖括号和所有非 ASCII。同一条链接写成中文还是 `%E4…` 要得出同一个结果。 */
private val UNSAFE_IN_PATH_OR_QUERY = Regex("[^!#-;=?-~]+")

/** 保证 path 段至少为 `/`；锚点前的空白、引号、尖括号和非 ASCII 字符补转义，已有转义与锚点原样保留。 */
private fun normalizePathTail(tail: String): String {
    val fragmentStart = tail.indexOf('#').let { if (it < 0) tail.length else it }
    val head = UNSAFE_IN_PATH_OR_QUERY.replace(tail.substring(0, fragmentStart)) {
        encodeUrlComponent(it.value).replace("+", "%20")
    }
    return (if (head.startsWith('/')) head else "/$head") + tail.substring(fragmentStart)
}

/** 按默认端口规则格式化端口后缀。 */
private fun formatPort(port: Int?, dropHttpDefault: Boolean, dropHttpsDefault: Boolean): String {
    if (port == null) return ""
    if (dropHttpDefault && port == 80) return ""
    if (dropHttpsDefault && port == 443) return ""
    return ":$port"
}

/**
 * [host] 是否在学校域名白名单里：`xjtu.edu.cn` 本身或它的任意子域（大小写不敏感，容忍末尾的根点）。
 * 只做字符串后缀判定，`xjtu.edu.cn.evil.com`、`notxjtu.edu.cn`、`evilxjtu.edu.cn` 一概不认。
 */
fun isSchoolHost(host: String?): Boolean {
    val h = host?.trim()?.lowercase()?.removeSuffix(".") ?: return false
    if (h.isEmpty()) return false
    return h == SCHOOL_ROOT || h.endsWith(".$SCHOOL_ROOT")
}

/**
 * 打开的是「网站导航」（xjtu-links.com，第三方整理的西交常用网站目录）这一页（#1020）。
 * 页里点开的多是校内服务，进页前要先把统一认证的登录态补新，点开时注进 WebView 的 TGC 才是活的。
 */
fun isXjtuLinksNavigation(url: String): Boolean {
    val trimmed = url.trim()
    if (trimmed.isEmpty() || trimmed.any { it.isWhitespace() }) return false
    val candidate = when {
        trimmed.startsWith("http://", ignoreCase = true) || trimmed.startsWith("https://", ignoreCase = true) -> trimmed
        OTHER_SCHEME_PREFIX.containsMatchIn(trimmed) -> return false
        else -> "https://$trimmed"
    }
    val host = parseSchoolHttpUrl(candidate)?.host?.removeSuffix(".") ?: return false
    return host == "xjtu-links.com" || host == "www.xjtu-links.com"
}

/**
 * 系统交进来的 http / https 学校链接 → 内置浏览器路由；不是学校链接返回 null。
 *
 * 不带用户信息、主机在学校白名单里。**不解析路径**：路径、查询串、锚点整条原样交给 WebView。
 * `http://` 链接统一升级成 `https://` 再加载，不把明文请求交给 WebView。
 * 若命中统一认证 / 开放平台登录中转页，则按 [unwrapLoginRelay] 还原为原始校务地址，
 * 且还原前后的主机都必须经过 [gateFor] 校验，不得绕过明确未批准的域名。
 */
fun schoolLinkTarget(raw: String?, gateFor: (String?) -> SchoolLinkGate = { SchoolLinkGate.APPROVED }): AppRoute.Browser? {
    val text = raw?.trim().orEmpty()
    if (text.isEmpty()) return null
    val url = parseSchoolHttpUrl(text) ?: return null
    if (!isSchoolHost(url.host)) return null
    // 原始链接与还原后的目标都按规范化后的主机查闸门（如 `login。xjtu.edu.cn` 规范化为 `login.xjtu.edu.cn`）
    if (gateFor(url.host) == SchoolLinkGate.NOT_APPROVED) return null
    // http 一律升级成 https（路径、查询串、锚点保留）；https 的原样保留用户给的写法
    val target = if (url.scheme == "http") url.upgradedHttps else text
    val relaySource = if (url.scheme == "http") url.upgradedHttps else url.canonical
    val unwrapped = unwrapLoginRelay(relaySource)?.takeIf {
        gateFor(parseSchoolHttpUrl(it)?.host) != SchoolLinkGate.NOT_APPROVED
    }
    // external：外部入口，不走 dzpz 登录门禁，直接 WebView.loadUrl
    return AppRoute.Browser(unwrapped ?: target, external = true)
}

/** 登录中转链最多剥几层（CAS → OAuth callbackAuthorize → 开放平台 authorizesw → 原始校务地址）。 */
private const val LOGIN_RELAY_MAX_DEPTH = 6

/**
 * 把一个「学校登录中转页」URL 还原成它最终要跳回的原始校务地址；不是中转页、或还原结果不可信时返回 null。
 *
 * 认三类中转：
 * - `login.xjtu.edu.cn` 的 `/cas/login`、`/cas/oauth2.0/callbackAuthorize`、`/cas/oauth2.0/authorize`；
 * - `org.xjtu.edu.cn/openplatform/oauth/authorize|authorizesw`（带 `redirectUri` / `redirect_uri`）；
 * - `cas.xjtu.edu.cn/login`（带 `TARGET`）。
 *
 * 从最内层取得的地址必须是 https、学校域名（[isSchoolHost]）、不带用户信息，且不再是中转页；
 * 途中任何一层缺失、不合法或形成环，都整体放弃返回 null。
 */
fun unwrapLoginRelay(raw: String?): String? {
    var current = raw?.trim()?.let(::parseSchoolHttpUrl) ?: return null
    if (!isLoginRelayUrl(current)) return null
    val seen = mutableSetOf(current.canonical)
    var depth = 0
    while (depth < LOGIN_RELAY_MAX_DEPTH) {
        depth++
        val next = relayTarget(current)?.let(::parseSchoolHttpUrl) ?: return null
        if (next.scheme != "https" || !isSchoolHost(next.host)) return null
        if (!seen.add(next.canonical)) return null
        current = next
        if (!isLoginRelayUrl(current)) return current.canonical
    }
    return null
}

/** 按主机与完整路径精确匹配学校登录中转页（大小写不敏感、容忍末尾 `/`），防止普通路径误命中。 */
private fun isLoginRelayUrl(url: ParsedHttpUrl): Boolean {
    val path = url.encodedPath.trimEnd('/').lowercase()
    return when (url.host) {
        "login.xjtu.edu.cn" -> path == "/cas/login" || path == "/cas/oauth2.0/callbackauthorize" || path == "/cas/oauth2.0/authorize"
        "org.xjtu.edu.cn" -> path == "/openplatform/oauth/authorize" || path == "/openplatform/oauth/authorizesw"
        "cas.xjtu.edu.cn" -> path == "/login"
        else -> false
    }
}

/** 中转页当前层指回的目标地址（已解码文本）；没有可用目标参数返回 null。 */
private fun relayTarget(url: ParsedHttpUrl): String? {
    val target = when (url.host) {
        "login.xjtu.edu.cn" -> url.queryParameter("service") ?: url.queryParameter("redirect_uri") ?: url.queryParameter("redirectUri")
        "org.xjtu.edu.cn" -> url.queryParameter("redirectUri") ?: url.queryParameter("redirect_uri")
        "cas.xjtu.edu.cn" -> url.queryParameter("TARGET")
        else -> null
    }
    return target?.trim()?.takeIf { it.isNotEmpty() }
}

/** 取第一个名为 [name] 的参数并解码；参数名区分大小写，没有 `=` 视为没有值，不完整的 `%` 按字面保留。 */
private fun ParsedHttpUrl.queryParameter(name: String): String? {
    val pair = encodedQuery?.split('&')?.firstOrNull { it.substringBefore('=') == name } ?: return null
    if ('=' !in pair) return null
    return decodeUrlComponentOrNull(STRAY_PERCENT.replace(pair.substringAfter('='), "%25"))
}

private val STRAY_PERCENT = Regex("%(?![0-9a-fA-F]{2})")

/**
 * 场馆预订的内置浏览器流程：统一认证入口（学校域名）→ 场馆 IP 上的支付页；
 * 或者直接落在场馆 IP 上的页面。只有这两种才把场馆会话的 cookie 注入 WebView。
 */
fun isVenueBrowserFlow(host: String?, destinationHost: String?): Boolean =
    host == VENUE_BROWSER_HOST || (destinationHost == VENUE_BROWSER_HOST && isSchoolHost(host))

/**
 * 内置浏览器这一页要不要带着学校站点会话（`site`）进来：学校域名、场馆流程，以及「网站导航」目录页。
 * 其它普通外链一律不带会话，避免自动登录被任意网址触发。
 */
fun browserCarriesCampusSession(host: String?, destinationHost: String?, url: String): Boolean =
    isSchoolHost(host) || isSchoolHost(destinationHost) || isVenueBrowserFlow(host, destinationHost) || isXjtuLinksNavigation(url)

/**
 * 内置浏览器把 App 的 cookie 注入 WebView 时允许使用的主机名列表。
 * [restrictToSchool] 为 true 时只放行学校域名白名单与场馆 IP。
 */
fun browserCookieDomains(domains: List<String>, restrictToSchool: Boolean): List<String> {
    val normalized = domains.map { it.trim().lowercase().removeSuffix(".") }.filter { it.isNotEmpty() }
    val allowed = if (restrictToSchool) normalized.filter { isSchoolHost(it) || it == VENUE_BROWSER_HOST } else normalized
    return allowed.distinct()
}

/** 「校园链接」页输入框的解析结果。 */
sealed interface SchoolLinkInput {
    /** 可以交给内置浏览器打开的完整地址。 */
    data class Open(val url: String) : SchoolLinkInput

    /** 不能打开：给用户看的原因。 */
    data class Invalid(val message: String) : SchoolLinkInput
}

private val INVALID_URL_MESSAGE: String get() = NetworkStrings.current.schoolLinksInvalidUrl
private val NOT_SCHOOL_MESSAGE: String get() = NetworkStrings.current.schoolLinksNotSchool

/**
 * 解析「校园链接」页输入框里的内容：粘贴的完整网址，或省了 `https://` 的主机名（如 `jwxt.xjtu.edu.cn/`）。
 * 只放行 http/https、主机在学校白名单里、不带用户信息的地址；`http://` 升级为 `https://`，登录中转页还原成原始校务地址。
 */
fun parseSchoolLinkInput(raw: String): SchoolLinkInput {
    val text = raw.trim()
    if (text.isEmpty()) return SchoolLinkInput.Invalid(NetworkStrings.current.schoolLinksEmptyInput)
    if (text.any { it.isWhitespace() }) return SchoolLinkInput.Invalid(INVALID_URL_MESSAGE)
    val candidate = when {
        text.startsWith("http://", ignoreCase = true) || text.startsWith("https://", ignoreCase = true) -> text
        OTHER_SCHEME_PREFIX.containsMatchIn(text) -> return SchoolLinkInput.Invalid(INVALID_URL_MESSAGE)
        else -> "https://$text"
    }
    val url = parseSchoolHttpUrl(candidate) ?: return SchoolLinkInput.Invalid(INVALID_URL_MESSAGE)
    if (!isSchoolHost(url.host)) return SchoolLinkInput.Invalid(NOT_SCHOOL_MESSAGE)
    val target = if (url.scheme == "http") url.upgradedHttps else candidate
    return SchoolLinkInput.Open(unwrapLoginRelay(target) ?: target)
}

/** `DomainVerificationUserState` 里单个域名的状态值（与系统常量一致，写成字面量便于跨平台单测）。 */
object SchoolDomainState {
    const val NONE = 0
    const val SELECTED = 1
    const val VERIFIED = 2
}

/** 本应用对学校域名的接管状态。 */
enum class SchoolLinksStatus {
    /** 已生效：系统会把学校链接交给本应用。 */
    ACTIVE,

    /** 部分生效：声明的主机里只有一部分获准。 */
    PARTIAL,

    /** 没生效：系统没允许，或链接被别的应用接管。 */
    INACTIVE,

    /** 读不到系统状态（系统实现差异 / 单元测试环境）。 */
    UNKNOWN,
}

/** 状态卡用的摘要。[approvedHosts] / [totalHosts] 只统计学校域名那几条声明。 */
data class SchoolLinksSummary(
    val status: SchoolLinksStatus,
    val approvedHosts: Int = 0,
    val totalHosts: Int = 0,
)

/** 清单里声明的学校主机键：根域 `xjtu.edu.cn` + 通配 `*.xjtu.edu.cn`。 */
val SCHOOL_LINK_HOST_KEYS: List<String> = listOf(SCHOOL_ROOT, "*.$SCHOOL_ROOT")

/** 清单里声明的学校主机条数：根域 + 通配。 */
const val SCHOOL_LINK_HOST_COUNT = 2

/**
 * 把系统的 `isLinkHandlingAllowed` 与 `hostToStateMap` 归纳成页面状态。
 * 只有 `SELECTED` 或 `VERIFIED` 算获准；分母固定为清单声明的两条学校主机 [SCHOOL_LINK_HOST_KEYS]。
 */
fun summarizeSchoolLinks(
    linkHandlingAllowed: Boolean?,
    hostStates: Map<String, Int>?,
): SchoolLinksSummary {
    if (linkHandlingAllowed == null || hostStates == null) return SchoolLinksSummary(SchoolLinksStatus.UNKNOWN)
    val normalized = hostStates.entries.associate { (k, v) -> k.trim().lowercase() to v }
    val approved = SCHOOL_LINK_HOST_KEYS.count { key ->
        val state = normalized[key]
        state == SchoolDomainState.SELECTED || state == SchoolDomainState.VERIFIED
    }
    val total = SCHOOL_LINK_HOST_COUNT
    val status = when {
        !linkHandlingAllowed || approved == 0 -> SchoolLinksStatus.INACTIVE
        approved >= total -> SchoolLinksStatus.ACTIVE
        else -> SchoolLinksStatus.PARTIAL
    }
    return SchoolLinksSummary(status, approved, total)
}

/** 页面状态卡用的文案。 */
data class SchoolLinksCopy(
    val title: String,
    val detail: String,
    val actionLabel: String,
)

/** 卡片里常显的功能说明。 */
val SCHOOL_LINKS_EFFECT: String get() = NetworkStrings.current.schoolLinksEffect

/** 「开关打不开，或列表里找不到岱宗盒子？」折叠项的标题与说明。 */
val SCHOOL_LINKS_TROUBLESHOOT_TITLE: String get() = NetworkStrings.current.schoolLinksTroubleshootTitle
val SCHOOL_LINKS_TROUBLESHOOT_BODY: String get() = NetworkStrings.current.schoolLinksTroubleshootBody

/** 按授权摘要生成页面状态卡文案。 */
fun schoolLinksCopy(summary: SchoolLinksSummary): SchoolLinksCopy = when (summary.status) {
    SchoolLinksStatus.ACTIVE -> SchoolLinksCopy(
        title = NetworkStrings.current.schoolLinksStatusActiveTitle,
        detail = NetworkStrings.current.schoolLinksStatusActiveDetail,
        actionLabel = NetworkStrings.current.schoolLinksStatusActiveAction,
    )
    SchoolLinksStatus.PARTIAL -> SchoolLinksCopy(
        title = NetworkStrings.current.schoolLinksStatusPartialTitle(summary.approvedHosts, summary.totalHosts),
        detail = NetworkStrings.current.schoolLinksStatusPartialDetail,
        actionLabel = NetworkStrings.current.schoolLinksStatusPartialAction,
    )
    SchoolLinksStatus.INACTIVE -> SchoolLinksCopy(
        title = NetworkStrings.current.schoolLinksStatusInactiveTitle,
        detail = NetworkStrings.current.schoolLinksStatusInactiveDetail,
        actionLabel = NetworkStrings.current.schoolLinksStatusInactiveAction,
    )
    SchoolLinksStatus.UNKNOWN -> SchoolLinksCopy(
        title = NetworkStrings.current.schoolLinksStatusUnknownTitle,
        detail = NetworkStrings.current.schoolLinksStatusUnknownDetail,
        actionLabel = NetworkStrings.current.schoolLinksStatusUnknownAction,
    )
}

/** 学校链接授权闸门：防止导出的入口在未获用户批准时被第三方借道拉起。 */
enum class SchoolLinkGate {
    /** 总开关开着，且这条链接对应的学校域名是 SELECTED 或 VERIFIED。 */
    APPROVED,

    /** 有明确证据没批准：总开关关着，或系统列出了该域名且状态为 NONE。 */
    NOT_APPROVED,

    /** 读不到系统状态或系统未列出该域名：无法核对，不拦。 */
    UNKNOWN,
}

/** 按系统授权状态判断 [host] 这条 http/https 学校链接能不能接。 */
fun schoolLinkGate(host: String?, linkHandlingAllowed: Boolean?, hostStates: Map<String, Int>?): SchoolLinkGate {
    if (linkHandlingAllowed == null || hostStates == null) return SchoolLinkGate.UNKNOWN
    if (!linkHandlingAllowed) return SchoolLinkGate.NOT_APPROVED
    val h = host?.trim()?.lowercase()?.removeSuffix(".") ?: return SchoolLinkGate.UNKNOWN
    if (!isSchoolHost(h)) return SchoolLinkGate.UNKNOWN
    val key = if (h == SCHOOL_ROOT) SCHOOL_ROOT else "*.$SCHOOL_ROOT"
    val state = hostStates[key] ?: return SchoolLinkGate.UNKNOWN
    return if (state == SchoolDomainState.SELECTED || state == SchoolDomainState.VERIFIED) {
        SchoolLinkGate.APPROVED
    } else {
        SchoolLinkGate.NOT_APPROVED
    }
}

/** 是否为三星设备厂商（One UI 设置 Intent 绕行判定）。 */
fun isSamsungManufacturer(manufacturer: String?): Boolean =
    manufacturer?.trim().equals("samsung", ignoreCase = true)

/**
 * 内置浏览器主框架加载失败时的错误页文案；null = 不当作错误。
 * 错误码对应 `WebViewClient.ERROR_*`（非 `net::ERR_*`）。
 */
fun browserLoadErrorMessage(isMainFrame: Boolean, errorCode: Int): String? {
    if (!isMainFrame) return null
    return when (errorCode) {
        // 连接超时 / 服务器响应超时（ERROR_TIMEOUT）
        -8 -> NetworkStrings.current.schoolLinksErrTimeout
        // 找不到服务器 / 连不上服务器
        -2 -> NetworkStrings.current.schoolLinksErrHostLookup
        -6 -> NetworkStrings.current.schoolLinksErrConnect
        // 安全连接失败
        -11, -4, -5 -> NetworkStrings.current.schoolLinksErrHttps
        // 重定向循环
        -9 -> NetworkStrings.current.schoolLinksErrRedirectLoop
        // 地址不合法 / 不支持的协议
        -10, -12 -> NetworkStrings.current.schoolLinksErrUnsupportedUrl
        // 被系统或管理员拦截、疑似危险网站
        -16 -> NetworkStrings.current.schoolLinksErrBlocked
        // 请求过于频繁
        -15 -> NetworkStrings.current.schoolLinksErrTooManyRequests
        // 本地文件不存在（content:// 图片等）
        -13, -14 -> NetworkStrings.current.schoolLinksErrNotFound
        // 其余错误码（含旧页面被过滤后走到这里的真失败）统一按通用失败提示
        else -> NetworkStrings.current.schoolLinksErrGeneric
    }
}
