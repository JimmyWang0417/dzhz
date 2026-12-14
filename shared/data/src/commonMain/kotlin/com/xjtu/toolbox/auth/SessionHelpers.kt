package com.xjtu.toolbox.auth

fun LoginType.siteKey(): String = when (this) {
    LoginType.JWXT -> "jwxt"
    LoginType.JWAPP -> "jwapp"
    LoginType.YWTB -> "ywtb"
    LoginType.LIBRARY -> "library"
    LoginType.CAMPUS_CARD -> "campus_card"
    LoginType.DZPZ -> "dzpz"
    LoginType.VENUE -> "venue"
    LoginType.LMS -> "lms"
    LoginType.LMS_NEW -> LmsNewSession.SITE_KEY
    LoginType.JIAOCAI -> "jiaocai"
    LoginType.COUPON -> "coupon"
    LoginType.FITNESS -> "fitness"
    LoginType.ATTENDANCE -> "new_attendance"
    LoginType.ICLASSFACE -> "iclassface"
    LoginType.QMS -> QmsSession.SITE_KEY
    LoginType.SS -> SsSession.SITE_KEY
}

/**
 * @param userInitiated 用户正在前台等这次结果（点功能入口）。为 true 时豁免站点级 60 秒失败冷却
 * ——防刷仍由 CasGate 的全局串行 + 失败退避 + 密码熔断保证。
 * @param silent 后台路径（首页刷新、预热、屁岱的工具调用）必须传 true：撞上短信验证时抛
 * [MfaRequiredException] 直接退出，**不弹窗也不发短信**。用户没有主动要求的登录，
 * 不该让他的手机突然收到验证码。
 */
suspend fun SessionManager.ensureSite(
    siteKey: String,
    userInitiated: Boolean = false,
    silent: Boolean = false,
): SiteSession {
    val site = getSite(siteKey)
    // 凭据连同它所属的账号代数一起取：登录途中切了号，这份凭据就不会被放进新账号的会话
    val (creds, epoch) = credentialsWithEpoch() ?: throw AuthExpiredException(site.siteName, "未配置凭据")
    site.ensureLogin(creds.first, creds.second, userInitiated = userInitiated, silent = silent, accountEpoch = epoch)
    return site
}

suspend fun SessionManager.ensureSite(
    type: LoginType,
    userInitiated: Boolean = false,
    silent: Boolean = false,
): SiteSession = ensureSite(type.siteKey(), userInitiated, silent)

/**
 * 打开学堂网页（作业提交页）之前：学堂会话和统一认证的登录态都补到可用，内置浏览器注进去就能免密进，
 * 见 [LmsSession.ensureWebSso]、[LmsNewSession.ensureWebSso]。[type] 是从哪个思源进来的。
 */
suspend fun SessionManager.ensureLmsWebSso(type: LoginType = LoginType.LMS) {
    val site = getSite(type.siteKey())
    val creds = credentials ?: throw AuthExpiredException(site.siteName, "未配置凭据")
    when (site) {
        is LmsSession -> site.ensureWebSso(creds.first, creds.second)
        is LmsNewSession -> site.ensureWebSso(creds.first, creds.second)
    }
}

/**
 * 打开「官方服务」页时把统一认证的登录态补新，见 [YwtbSession.ensureWebSso]。
 * 前台登录（用户在场，可能弹短信验证）；凭据连同账号代数一起取，途中切号不会登错账号。
 */
suspend fun SessionManager.ensureYwtbWebSso() {
    val site = getSite(YwtbSession.SITE_KEY) as? YwtbSession ?: return
    val (creds, epoch) = credentialsWithEpoch() ?: throw AuthExpiredException(site.siteName, "未配置凭据")
    site.ensureWebSso(creds.first, creds.second, epoch)
}
