package com.xjtu.toolbox.browser

import android.content.Context
import android.content.Intent
import android.content.pm.verify.domain.DomainVerificationManager
import android.net.Uri
import android.provider.Settings
import com.xjtu.toolbox.nav.AppRoute
import com.xjtu.toolbox.platform.showBriefMessage
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull

/**
 * 学校链接接管（#1056）的判定与系统交互，全部收在这一个文件里，纯逻辑部分可直接单测。
 *
 * 背景：Android 12 起应用可以在清单里声明要接管的学校域名（http 与 https，均带 host），由用户在系统「打开支持的链接」里批准；
 * 学校网站不放 `assetlinks.json`，所以清单刻意不写 `autoVerify`，只能手动批准。这里负责：
 * 1. 学校域名白名单（自动登录、cookie 注入、链接入口都只认它）；
 * 2. 读系统给本应用的域名授权状态（`DomainVerificationManager`）；
 * 3. 跳系统设置的 Intent 链（三星 One UI 的已知崩溃绕行）；
 * 4. 内置浏览器加载失败时的错误文案。
 */

/** 学校根域名。子域（jwxt、ywtb、library……）都挂在它下面。 */
internal const val SCHOOL_ROOT = "xjtu.edu.cn"

/**
 * 体育场馆系统部署在独立 IP 上，不在 `xjtu.edu.cn` 下（见 VenueLogin.BASE_URL）。
 * 场馆预订页自己发起的「先过统一认证、再落到支付页」是应用内受控流程，白名单单独放行这一台主机。
 */
internal const val VENUE_BROWSER_HOST = "202.117.17.144"

/** 系统「按域名管理链接」的设置页。没有公开常量，只能写字面量（Android 12+ 可用）。 */
internal const val ACTION_MANAGE_DOMAIN_URLS = "android.settings.MANAGE_DOMAIN_URLS"

/**
 * [host] 是否在学校域名白名单里：`xjtu.edu.cn` 本身或它的任意子域（大小写不敏感，容忍末尾的根点）。
 * 只做字符串后缀判定，`xjtu.edu.cn.evil.com`、`notxjtu.edu.cn`、`evilxjtu.edu.cn` 一概不认。
 */
internal fun isSchoolHost(host: String?): Boolean {
    val h = host?.trim()?.lowercase()?.removeSuffix(".") ?: return false
    if (h.isEmpty()) return false
    return h == SCHOOL_ROOT || h.endsWith(".$SCHOOL_ROOT")
}

/**
 * 系统交进来的 http / https 学校链接 → 内置浏览器路由；不是学校链接返回 null。
 *
 * 不带用户信息、主机在学校白名单里。**不解析路径**：路径、查询串、锚点整条原样交给 WebView，
 * 学校系统自己认不认得由它的页面决定，App 不做「无法识别路径」的兜底 UI。
 *
 * `http://` 的学校链接也接（#1056 真机反馈）：在任意文字里选中一个不带 `https://` 的学校链接点系统菜单的
 * 「打开」，系统（TextClassifier / Linkify）会按 `http://` 把它交出来；只认 https 时这类链接永远进不了盒子。
 * 收到后**统一升级成 https 再加载**，不把明文请求交给 WebView。
 *
 * 例外（#1056 真机反馈，小米 17 Pro Max 微信实测）：从微信里「在默认浏览器打开」交过来的链接，往往是微信
 * 内置浏览器已经跟完重定向、**停在统一认证登录页**之后的 URL（`login.xjtu.edu.cn/cas/login?service=…` 或
 * `org.xjtu.edu.cn/openplatform/oauth/authorizesw?redirect_uri=…`）。这种「中转页地址」不是用户想打开的页面：
 * 里面的 `service` / `redirect_uri` 是一次性票据参数，微信那一侧已经把会话/票据用掉了，盒子再打开要么停在
 * 另一张登录页、要么带着失效的 code/ticket 回跳得到 404。把它还原成最初的校务地址（[unwrapLoginRelay]），
 * 盒子按原地址重新走一遍自动登录即可。
 */
internal fun schoolLinkTarget(raw: String?, gateFor: (String?) -> SchoolLinkGate = { SchoolLinkGate.APPROVED }): AppRoute.Browser? {
    val text = raw?.trim().orEmpty()
    if (text.isEmpty()) return null
    val url = text.toHttpUrlOrNull() ?: return null
    if (url.scheme != "https" && url.scheme != "http") return null
    if (url.username.isNotEmpty() || url.password.isNotEmpty()) return null
    if (!isSchoolHost(url.host)) return null
    // 原始链接与还原后的目标都按 okhttp 规范化后的主机查闸门（#1056 审查：`login。xjtu.edu.cn` 这种全角句点写法
    // 经 HttpUrl 规范化后就是 `login.xjtu.edu.cn`，拿原始字符串查会对不上系统里的键而误判成「读不到状态」放行）。
    if (gateFor(url.host) == SchoolLinkGate.NOT_APPROVED) return null
    // http 一律升级成 https（路径、查询串、锚点保留）；https 的原样保留用户给的写法
    val upgraded = url.newBuilder().scheme("https").build().toString()
    val target = if (url.scheme == "http") upgraded else text
    // 中转还原会换掉去处（例如 login 子域 → 根域或别的子域）：还原后的目标域名也必须没有被系统明确拒绝授权，
    // 否则只批了通配 `*.xjtu.edu.cn`、没批根域 `xjtu.edu.cn` 时，一条 login 子域上的中转链接会被改写成
    // 根域链接并以带统一认证会话的浏览器打开（#1056 审查）。目标明确未批准就不还原，按原 URL 打开。
    val relaySource = if (url.scheme == "http") upgraded else url.toString()
    val unwrapped = unwrapLoginRelay(relaySource)?.takeIf { gateFor(it.toHttpUrlOrNull()?.host) != SchoolLinkGate.NOT_APPROVED }
    // external：这是从系统 / 粘贴进来的外部入口，不走 dzpz 的登录门禁，直接 WebView.loadUrl
    return AppRoute.Browser(unwrapped ?: target, external = true)
}

/** 登录中转链最多剥几层（CAS → OAuth callbackAuthorize → 开放平台 authorizesw → 原始校务地址）。 */
private const val LOGIN_RELAY_MAX_DEPTH = 6

/**
 * 把一个「学校登录中转页」URL 还原成它最终要跳回的原始校务地址；不是中转页、或还原结果不可信时返回 null。
 *
 * 认三类中转：
 * - `login.xjtu.edu.cn` 的 `/cas/login`、`/cas/oauth2.0/callbackAuthorize`、`/cas/oauth2.0/authorize`（CAS；`service` 或
 *   `redirect_uri` 本身可能又是下一跳登录中转，逐层剥）；
 * - `org.xjtu.edu.cn/openplatform/oauth/authorize|authorizesw`（学校开放平台 OAuth，带 `redirectUri` / `redirect_uri`）；
 * - `cas.xjtu.edu.cn/login`（老式 CAS 入口，带 `TARGET`）。
 *
 * 从最内层取得的地址必须是 https、学校域名（[isSchoolHost]）、不带用户信息，且**不再是中转页**；途中任何一层的
 * 目标缺失、不合法、或绕回已经走过的地址，都整体放弃（返回 null，调用方按原 URL 打开，不做部分改写）。
 * 中间层（callbackAuthorize、authorizesw 包一层）被整层剥掉：盒子拿着有效登录态直接回原校务地址，不用再走一次
 * 已被别人用掉的 code/ticket。最外层中转页自己的 `ticket` / `code` / `state` 等一次性参数不会带进结果。
 *
 * 不是中转页（普通校务页面）返回 null——调用方保持原样打开，不做任何改写。
 */
internal fun unwrapLoginRelay(raw: String?): String? {
    var current = raw?.trim().orEmpty().toHttpUrlOrNull() ?: return null
    if (!isLoginRelayUrl(current)) return null
    val seen = mutableSetOf(current.toString())
    var depth = 0
    while (depth < LOGIN_RELAY_MAX_DEPTH) {
        depth++
        val nextRaw = relayTarget(current) ?: return null
        val next = nextRaw.toHttpUrlOrNull() ?: return null
        if (next.scheme != "https" || next.username.isNotEmpty() || next.password.isNotEmpty() || !isSchoolHost(next.host)) return null
        if (!seen.add(next.toString())) return null
        current = next
        if (!isLoginRelayUrl(current)) return current.toString()
    }
    return null
}

/**
 * 这个地址是不是学校登录链的中转页（按主机 + **完整路径**精确认，不看参数；用于剥壳终止与防环）。
 *
 * 路径必须与真实中转端点逐段相等（大小写不敏感、容忍末尾多一个 `/`），不能用 `contains` 之类的子串匹配：
 * 普通校务页面的路径里碰巧带着 `/cas/login`、`/login` 这类片段时，如果又带了 `service` / `redirect_uri` /
 * `TARGET` 参数，就会被误当成中转页而改写到另一个学校地址（#1056 审查）。
 */
private fun isLoginRelayUrl(url: okhttp3.HttpUrl): Boolean {
    val host = url.host.lowercase()
    val path = url.encodedPath.trimEnd('/').lowercase()
    return when (host) {
        "login.xjtu.edu.cn" -> path == "/cas/login" || path == "/cas/oauth2.0/callbackauthorize" || path == "/cas/oauth2.0/authorize"
        "org.xjtu.edu.cn" -> path == "/openplatform/oauth/authorize" || path == "/openplatform/oauth/authorizesw"
        "cas.xjtu.edu.cn" -> path == "/login"
        else -> false
    }
}

/**
 * 中转页这一层指回的目标地址（已解码文本）；该层没有可用的目标参数返回 null。
 *
 * 形态来自实测的未登录跳转链（jwxt → org 开放平台 → login CAS）：
 *   login.xjtu.edu.cn/cas/login?service=login.xjtu.edu.cn/cas/oauth2.0/callbackAuthorize?redirect_uri=org.xjtu.edu.cn/openplatform/oauth/authorizesw?redirect_uri=jwxt…
 */
private fun relayTarget(url: okhttp3.HttpUrl): String? {
    val host = url.host.lowercase()
    val target = when (host) {
        "login.xjtu.edu.cn" -> url.queryParameter("service") ?: url.queryParameter("redirect_uri") ?: url.queryParameter("redirectUri")
        "org.xjtu.edu.cn" -> url.queryParameter("redirectUri") ?: url.queryParameter("redirect_uri")
        "cas.xjtu.edu.cn" -> url.queryParameter("TARGET")
        else -> null
    }
    return target?.trim()?.takeIf { it.isNotEmpty() }
}

/**
 * 场馆预订的内置浏览器流程：统一认证入口（学校域名）→ 场馆 IP 上的支付页；
 * 或者直接落在场馆 IP 上的页面。只有这两种才把场馆会话的 cookie 注入 WebView。
 */
internal fun isVenueBrowserFlow(host: String?, destinationHost: String?): Boolean =
    host == VENUE_BROWSER_HOST || (destinationHost == VENUE_BROWSER_HOST && isSchoolHost(host))

/**
 * 内置浏览器这一页要不要带着学校站点会话（`site`）进来：学校域名、场馆流程，以及「网站导航」目录页。
 *
 * 目录页（xjtu-links.com）自己的域不是学校域，拿不到任何会话 cookie——注入仍受
 * [browserCookieDomains] 的学校白名单约束；但它是校内服务的目录：点开校内链接时要靠这份会话
 * 补新 TGC、按当前访问方式决定是否改写成 WebVPN 网关地址（#1020）。少了它，补新照样跑，
 * 新 cookie 却注不进去，点开校内站点还得重新登录。
 * 其它普通外链一律不带会话——自动登录（cookie / TGC 注入）绝不能被任意网址触发（#1056）。
 */
internal fun browserCarriesCampusSession(host: String?, destinationHost: String?, url: String): Boolean =
    isSchoolHost(host) || isSchoolHost(destinationHost) || isVenueBrowserFlow(host, destinationHost) || isXjtuLinksNavigation(url)

/**
 * 内置浏览器把 App 的 cookie 注入 WebView 时允许使用的主机名列表。
 *
 * [restrictToSchool] 为 true 时（普通内置浏览器、学校链接入口）只放行学校域名白名单与场馆 IP：
 * 自动登录（TGC 等 cookie 注入）绝不能被任意网址触发。插件页声明的关联站点、体育乐跑等受控页
 * 有自己的白名单与会话流程，传 false 保持原样。
 */
internal fun browserCookieDomains(domains: List<String>, restrictToSchool: Boolean): List<String> {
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

private const val INVALID_URL_MESSAGE = "这不是一个有效的网址，请检查后重试"
private const val NOT_SCHOOL_MESSAGE = "只支持 xjtu.edu.cn 的校园链接（含子域名）"

/** 开头就是别的带 `://` 的协议（ftp://、xjtu://、file://…）：scheme 在第一段，不能当省了协议的主机名去补 https。 */
private val OTHER_SCHEME_PREFIX = Regex("^[a-zA-Z][a-zA-Z0-9+.-]*://")

/**
 * 解析「校园链接」页输入框里的内容：粘贴的完整网址，或省了 `https://` 的主机名（如 `jwxt.xjtu.edu.cn/`）。
 * 只放行 http/https、主机在学校白名单里、不带用户信息的地址（与清单接管的口径一致）；其他一律说明原因，不替用户去搜网页。
 * `http://` 的学校链接同样接受，并统一升级成 `https://` 再打开（#1056：系统选中文字后点「打开」交来的常是 http）。
 * 非 http(s) 的 scheme：开头的 `://` 协议（ftp、xjtu、file…）直接归到「不是有效网址」；`javascript:` 这类没有 `://`
 * 的由 `toHttpUrlOrNull()` 拒掉，同样归到「不是有效网址」。
 *
 * 粘贴进来的若是统一认证 / 开放平台的**登录中转页**（`login.xjtu.edu.cn/cas/login?service=…` 这种，微信里
 * 「在默认浏览器打开」传出来的常是它），与实际打开时一样还原成原始校务地址（[unwrapLoginRelay]），
 * 避免盒子带着已失效的票据去回跳得到 404（#1056 真机反馈）。
 */
internal fun parseSchoolLinkInput(raw: String): SchoolLinkInput {
    val text = raw.trim()
    if (text.isEmpty()) return SchoolLinkInput.Invalid("请先粘贴或输入校园链接")
    // 中间带空白说明不是一条链接（粘贴了带标题的分享文本也算），不猜
    if (text.any { it.isWhitespace() }) return SchoolLinkInput.Invalid(INVALID_URL_MESSAGE)
    // 协议头只看开头（RFC 3986 的 scheme 形态）：省了协议的链接，查询串里完全可能带着 `service=https://…`
    // 这样的 `://`（如 `login.xjtu.edu.cn/cas/login?service=https://…`），不能因为正文中间出现 `://`
    // 就当成已带协议头；开头是别的带 `://` 的协议（ftp://、xjtu://、file://…）仍归到「不是有效网址」。
    val candidate = when {
        text.startsWith("http://", ignoreCase = true) || text.startsWith("https://", ignoreCase = true) -> text
        OTHER_SCHEME_PREFIX.containsMatchIn(text) -> return SchoolLinkInput.Invalid(INVALID_URL_MESSAGE)
        else -> "https://$text"
    }
    val url = candidate.toHttpUrlOrNull() ?: return SchoolLinkInput.Invalid(INVALID_URL_MESSAGE)
    if (url.username.isNotEmpty() || url.password.isNotEmpty()) return SchoolLinkInput.Invalid(INVALID_URL_MESSAGE)
    if (!isSchoolHost(url.host)) return SchoolLinkInput.Invalid(NOT_SCHOOL_MESSAGE)
    val target = if (url.scheme == "http") url.newBuilder().scheme("https").build().toString() else candidate
    return SchoolLinkInput.Open(unwrapLoginRelay(target) ?: target)
}

/** `DomainVerificationUserState` 里单个域名的状态值（与系统常量一致，写成字面量便于纯 JVM 单测）。 */
internal object SchoolDomainState {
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

/**
 * 状态卡用的摘要。[approvedHosts] / [totalHosts] 只统计学校域名那几条声明。
 */
data class SchoolLinksSummary(
    val status: SchoolLinksStatus,
    val approvedHosts: Int = 0,
    val totalHosts: Int = 0,
)

/** 清单里声明的学校主机键：根域 `xjtu.edu.cn` + 通配 `*.xjtu.edu.cn`（与 [SchoolLinkGate] 查键、AndroidManifest 的 `<data android:host>` 一致）。 */
internal val SCHOOL_LINK_HOST_KEYS = listOf(SCHOOL_ROOT, "*.$SCHOOL_ROOT")

/** 清单里声明的学校主机条数：根域 + 通配。 */
internal const val SCHOOL_LINK_HOST_COUNT = 2

/**
 * 把系统的 `isLinkHandlingAllowed` 与 `hostToStateMap` 归纳成页面状态。
 *
 * 口径：只有 `SELECTED`（用户手动选的本应用）或 `VERIFIED`（自动验证通过）算获准；`NONE` 不算，
 * 系统没返回的键也按「未获准」算（不能当作已批准）。`isLinkHandlingAllowed == false`（应用级总开关关了）
 * 时即使某个域名记着选中也不算生效。分母固定是清单声明的两条学校主机 [SCHOOL_LINK_HOST_KEYS]——
 * 个别 ROM 的 `hostToStateMap` 只返回其中一条（比如只回根域），若拿「回来的条数」作分母就会把 1/1
 * 判成全部批准、显示「已设为默认打开」，可另一类链接（通配子域或根域）并没有被批准（#1056 审查）。
 * 只统计学校主机，别的主机即使获批也不影响结论。
 */
internal fun summarizeSchoolLinks(
    linkHandlingAllowed: Boolean?,
    hostStates: Map<String, Int>?,
): SchoolLinksSummary {
    if (linkHandlingAllowed == null || hostStates == null) return SchoolLinksSummary(SchoolLinksStatus.UNKNOWN)
    // 系统键大小写不敏感匹配（个别厂商返回的键带大写）；通配与根域分开计数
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

/** 页面状态卡用的文案（#1056 文案精简：只留用户一眼要看到的状态与操作，细节收进下方折叠项）。 */
data class SchoolLinksCopy(
    val title: String,
    val detail: String,
    val actionLabel: String,
)

/**
 * 卡片里常显的功能说明：用户必须知道的效果、范围与未开启时的行为直接用一两句话写在状态卡里，
 * 不再单开「开启后会怎样」卡片。http 升级、手动批准、部分开启等细节留在下方折叠项。
 */
internal const val SCHOOL_LINKS_EFFECT =
    "点 xjtu.edu.cn 及子域名的校园链接时，直接用岱宗盒子打开，带着统一认证登录态，不用再输密码。" +
        "没开启时仍走原来的浏览器。"

/**
 * 「开关打不开，或列表里找不到岱宗盒子？」折叠项的标题与说明。
 *
 * 口径更正（对照 AOSP `DomainVerificationService`，Android 12 / 13 / 14 / main 行为一致）：
 * 用户为某个应用选中域名时，`setDomainVerificationUserSelectionInternal` 会调用
 * `revokeOtherUserSelectionsLocked`，把同一域名从其他应用（同为手动选中级别）那里撤销并改交给本应用。
 * 所以「学校域名被其他应用占用」不会让本应用的开关灰掉或打不开，旧文案「先关闭其他应用的『打开支持的链接』」
 * 是误导，已删除。只有持有更高审批级别（如自动验证 VERIFIED、系统级授权）的应用才会让手动选择失败，
 * 而学校域名没有 `assetlinks.json`，普通应用不会自动验证通过。实际找不到开关/选项是灰的，多见于厂商 ROM 的差异
 * （只给总开关、入口名称不同）或设备受管理员策略管理（工作资料、家长控制）。
 */
internal const val SCHOOL_LINKS_TROUBLESHOOT_TITLE = "开关打不开，或列表里找不到岱宗盒子？"
internal const val SCHOOL_LINKS_TROUBLESHOOT_BODY =
    "按 Android 原生规则，其他应用选过学校域名不会让开关打不开：选中岱宗盒子时，系统会自动把域名改交给岱宗盒子。" +
        "如果确实找不到开关或选项是灰的，可能是厂商系统只提供总开关、入口在「默认应用」里，或设备被工作资料、家长控制等管理员策略锁定。"

internal fun schoolLinksCopy(summary: SchoolLinksSummary): SchoolLinksCopy = when (summary.status) {
    SchoolLinksStatus.ACTIVE -> SchoolLinksCopy(
        title = "已设为默认打开",
        detail = "现在点 xjtu.edu.cn 的校园链接，系统会交给岱宗盒子打开。",
        actionLabel = "查看系统设置",
    )
    SchoolLinksStatus.PARTIAL -> SchoolLinksCopy(
        title = "已部分开启（${summary.approvedHosts}/${summary.totalHosts}）",
        detail = "部分校园链接已经交给岱宗盒子，还有一部分没生效。",
        actionLabel = "去系统设置开启全部",
    )
    SchoolLinksStatus.INACTIVE -> SchoolLinksCopy(
        title = "还没开启",
        detail = "系统目前不会把校园链接交给岱宗盒子。",
        actionLabel = "去系统设置开启",
    )
    SchoolLinksStatus.UNKNOWN -> SchoolLinksCopy(
        title = "读不到系统授权状态",
        detail = "可以到系统设置的「打开支持的链接」里查看，或直接在下面粘贴校园链接打开。",
        actionLabel = "去系统设置查看",
    )
}

/**
 * 读系统此刻给本应用的域名授权状态（Android 12+ `DomainVerificationManager`）。
 * 任何异常（厂商没实现、权限限制）都当作「读不到」，不崩、不瞎猜。
 */
internal fun readSchoolLinksSummary(context: Context): SchoolLinksSummary {
    val state = runCatching {
        val manager = context.getSystemService(DomainVerificationManager::class.java) ?: return@runCatching null
        manager.getDomainVerificationUserState(context.packageName)
    }.getOrNull() ?: return summarizeSchoolLinks(null, null)
    return summarizeSchoolLinks(state.isLinkHandlingAllowed, state.hostToStateMap)
}

/**
 * 学校链接授权闸门（#1056 审查）：`MainActivity` 是 exported，别的应用可以显式拉起它并塞一个学校网址；
 * 系统「默认打开」则只把链接交给用户批准过的应用。只看网址的话，未开启（或后来关掉）也能被借道发起
 * 带统一认证会话的校内请求（补新还可能弹短信验证）。
 */
internal enum class SchoolLinkGate {
    /** 总开关开着，且这条链接对应的学校域名是用户选中（SELECTED）或自动验证通过（VERIFIED）的。 */
    APPROVED,

    /** 有明确证据没批准：总开关关着，或系统列出了该域名的状态且是「未选中」（NONE）。 */
    NOT_APPROVED,

    /** 读不到系统状态，或系统没给出该域名的条目（个别 ROM 不填 hostToStateMap）：无法核对，不拦。 */
    UNKNOWN,
}

/**
 * 按系统此刻给本应用的授权状态，判断 [host] 这条 http/https 学校链接能不能接。
 *
 * 只认系统里真正生效的两条路：总开关开着 + 对应域名选中 / 已验证。
 * 清单声明的是根域 `xjtu.edu.cn` 与通配 `*.xjtu.edu.cn` 两条，系统按声明原样给键：
 * 根域查 `xjtu.edu.cn`，子域查 `*.xjtu.edu.cn`。
 * 查不到该键（或整个 map 为空）时归为 [SchoolLinkGate.UNKNOWN] 而不是拒绝——有些 ROM 的
 * `hostToStateMap` 不可靠，不能把那些机型上系统照常派发的链接全挡掉。
 */
internal fun schoolLinkGate(host: String?, linkHandlingAllowed: Boolean?, hostStates: Map<String, Int>?): SchoolLinkGate {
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

/** 问系统此刻的授权状态，得出 [host] 的闸门结论；任何异常都当作读不到（[SchoolLinkGate.UNKNOWN]）。 */
internal fun readSchoolLinkGate(context: Context, host: String?): SchoolLinkGate = readSchoolLinkGateResolver(context)(host)

/**
 * 读一次系统授权状态，返回「按主机查闸门」的函数（同一份快照）。学校链接解析时原始链接与还原后的目标
 * 各要查一次，共用一次读取（#1056 审查：目标域名也必须获准）。
 */
internal fun readSchoolLinkGateResolver(context: Context): (String?) -> SchoolLinkGate {
    val state = runCatching {
        val manager = context.getSystemService(DomainVerificationManager::class.java) ?: return@runCatching null
        manager.getDomainVerificationUserState(context.packageName)
    }.getOrNull() ?: return { SchoolLinkGate.UNKNOWN }
    return { host -> schoolLinkGate(host, state.isLinkHandlingAllowed, state.hostToStateMap) }
}

internal fun isSamsungManufacturer(manufacturer: String?): Boolean =
    manufacturer?.trim().equals("samsung", ignoreCase = true)

/**
 * 进系统设置的候选 Intent 链，按顺序尝试，第一个能拉起的就用。
 *
 * - 非三星：`ACTION_APP_OPEN_BY_DEFAULT_SETTINGS` 带 `package:`，直达本应用的「打开支持的链接」；
 * - 三星（One UI 4 / Android 12 起已知问题）：那个 Action 会直接把设置弄崩，**根本不尝试**，改走
 *   `MANAGE_DOMAIN_URLS`（按域名管理链接）；
 * - 再不行退回应用详情页，至少让用户能自己找到入口。
 *
 * 全部带 `FLAG_ACTIVITY_NEW_TASK`：调用方可能是非 Activity 的 Context。
 */
internal fun appLinksSettingsIntents(packageName: String, manufacturer: String?): List<Intent> {
    val byDefault = Intent(Settings.ACTION_APP_OPEN_BY_DEFAULT_SETTINGS, Uri.parse("package:$packageName"))
    val domainUrls = Intent(ACTION_MANAGE_DOMAIN_URLS)
    val details = Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", packageName, null))
    val chain = if (isSamsungManufacturer(manufacturer)) listOf(domainUrls, details) else listOf(byDefault, domainUrls, details)
    return chain.map { it.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK) }
}

/** 打开系统设置；整条链都拉不起来时给一句明确的去处。 */
internal fun openAppLinksSettings(
    context: Context,
    manufacturer: String? = android.os.Build.MANUFACTURER,
): Boolean {
    for (intent in appLinksSettingsIntents(context.packageName, manufacturer)) {
        if (runCatching { context.startActivity(intent) }.isSuccess) return true
    }
    showBriefMessage("无法打开系统设置，请到系统设置 → 应用 → 岱宗盒子 → 打开支持的链接里手动开启")
    return false
}

/**
 * 内置浏览器主框架加载失败时的错误页文案；null = 不当作错误。
 *
 * 子框架（iframe、统计脚本）失败不影响整页，不弹错误页。
 *
 * `onReceivedError(WebView, WebResourceRequest, WebResourceError)` 的 `errorCode` 是
 * **`WebViewClient.ERROR_*`**（`WebResourceError.getErrorCode()` 的公开契约；Chromium 在
 * `AwWebResourceError.convertErrorCode` 里已把 net error 映射成这组值，经 `WebResourceErrorAdapter`
 * 交给应用），不是 `net::ERR_*`。所以这里只认 Android 的常量；没列出的（含厂商私有扩展码）一律用兜底文案。
 *
 * 中止类（`ERROR_UNSUPPORTED_AUTH_SCHEME = -3`、`ERROR_IO = -7`、`ERROR_UNKNOWN = -1`、`ERROR_FAILED_SSL_HANDSHAKE = -11`）
 * 恰恰是页面被新导航顶掉或主动 stopLoading 时 Chromium 会上报的码（见 `AwContentsClientBridge.onReceivedError`），
 * 不能直接当错误弹页；调用方先按「失败地址是否仍是当前地址」过滤掉被顶掉的旧页面，
 * 走到这里的 -3 / -7 / -1 只可能是真失败，给兜底文案而不是吞掉。
 */
internal fun browserLoadErrorMessage(isMainFrame: Boolean, errorCode: Int): String? {
    if (!isMainFrame) return null
    return when (errorCode) {
        // 连接超时 / 服务器响应超时（Android 的 ERROR_TIMEOUT）
        -8 -> "网页打不开：连接超时，请检查网络后重试。"
        // 找不到服务器 / 连不上服务器
        -2 -> "网页打不开：找不到服务器，请检查网址或网络连接后重试。"
        -6 -> "网页打不开：连不上服务器，请检查网络后重试。"
        // 安全连接失败
        -11, -4, -5 -> "网页打不开：安全连接（HTTPS）失败。"
        // 重定向循环
        -9 -> "网页打不开：页面重定向次数过多。"
        // 地址不合法 / 不支持的协议
        -10, -12 -> "网页打不开：不支持或无效的链接。"
        // 被系统或管理员拦截、疑似危险网站
        -16 -> "网页打不开：已被系统或管理员拦截。"
        // 请求过于频繁
        -15 -> "网页打不开：请求过于频繁，请稍后重试。"
        // 本地文件不存在（content:// 图片等）
        -13, -14 -> "网页打不开：找不到要打开的内容。"
        // ERROR_UNSUPPORTED_AUTH_SCHEME / ERROR_IO / ERROR_UNKNOWN 等：多为页面被顶掉或主动停止，
        // 旧页面已被调用方过滤；能走到这里的按通用失败处理
        else -> "网页打不开，请检查网络后重试。"
    }
}
