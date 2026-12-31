package com.xjtu.toolbox.auth

import com.xjtu.toolbox.attendance.AttendanceLogin
import com.xjtu.toolbox.card.CampusCardContract
import com.xjtu.toolbox.util.safeParseJsonObject
import com.xjtu.toolbox.util.safeString

/** 各站点登录后换到什么凭证、请求里带什么、怎样算登录失效。键名和存在本机的登录状态一致，不能改。 */
internal object SiteRules {
    const val ATTENDANCE_TOKEN = "business_token"
    const val ATTENDANCE_BASE = "kq_base_url"
    const val AUTH_TOKEN = "auth_token"
    const val CARD_TOKEN = "access_token"
    const val YWTB_TOKEN = "id_token"
    const val DZPZ_USER = "user_id"
    private val CARD_OK = Regex("""^\s*\{\s*"code"\s*:\s*"?200\b""")

    fun tokens(login: XJTULogin): Map<String, String> = buildMap {
        fun put(name: String, value: String?) { if (!value.isNullOrBlank()) this@buildMap[name] = value }
        when (login) {
            is AttendanceLogin -> {
                put(ATTENDANCE_TOKEN, login.authToken)
                put(ATTENDANCE_BASE, login.resolvedBaseUrl)
            }
            is CouponLogin -> put(AUTH_TOKEN, login.authToken)
            is JwappLogin -> put(AUTH_TOKEN, login.authToken)
            is YwtbLogin -> put(YWTB_TOKEN, login.idToken)
            is DzpzLogin -> put(DZPZ_USER, login.userId)
            is CampusCardLogin -> {
                put(CARD_TOKEN, login.accessToken)
                put("card_account", login.cardAccount)
                put("user_name", login.userName)
                put("student_no", login.studentNo)
            }
        }
    }

    /** 每个业务请求都要带的头。 */
    fun headers(siteKey: String, token: (String) -> String?): Map<String, String> = buildMap {
        fun put(header: String, value: String?) { if (value != null) this@buildMap[header] = value }
        when (siteKey) {
            "new_attendance" -> {
                put(AttendanceLogin.TOKEN_HEADER, token(ATTENDANCE_TOKEN))
                put(AttendanceLogin.SYSTEM_HEADER, AttendanceLogin.SYSTEM_VALUE)
            }
            "coupon" -> put("Authorization", token(AUTH_TOKEN))
            "jwapp" -> put(JwappLogin.TOKEN_HEADER, token(AUTH_TOKEN))
            "ywtb" -> put(YwtbToken.HEADER, token(YWTB_TOKEN))
            "campus_card" -> {
                put("Synjones-Auth", token(CARD_TOKEN)?.let { "bearer $it" })
                put("synAccessSource", "h5")
            }
        }
    }

    /**
     * 这个状态码是不是登录失效。学堂的 403 是没有权限（活动结束后关掉下载、不是自己的课），重登也没用。
     */
    fun authStatus(siteKey: String, code: Int): Boolean = code == 401 || code == 403 && siteKey != "lms"

    /** 正文表明登录失效；统一认证登录页由各端先认过。[path] 是学校站点上的路径，不是网关的。 */
    fun expired(siteKey: String, path: String, contentType: String, body: String): Boolean {
        val html = contentType.contains("text/html", ignoreCase = true)
        return when (siteKey) {
            "new_attendance" -> AttendanceLogin.isExpired(body)
            "coupon" -> CouponLogin.isAuthFailureBody(body)
            "jwapp" -> JwappLogin.isAuthFailureBody(body)
            "ywtb" -> YwtbToken.expired(body)
            "campus_card" -> campusCardExpired(body)
            // 这两个站的接口只回 JSON，回网页就是被带去了登录页
            "qms" -> html && path.startsWith("/api/")
            "ss" -> html && path.endsWith(".do") && "Controller" in path
            "venue" -> VenueLogin.expired(path, body)
            else -> false
        }
    }

    /** 先看业务码：码是 200 时，流水里出现「未登录」这类字样不算失效。 */
    fun campusCardExpired(body: String): Boolean {
        if (!body.trimStart().startsWith('{')) return CampusCardContract.isAuthFailureBody(body)
        // 预读只有开头一段，长流水解析不了，看开头的业务码
        val root = runCatching { body.safeParseJsonObject() }.getOrNull()
            ?: return !CARD_OK.containsMatchIn(body) && CampusCardContract.isAuthFailureBody(body)
        return when (CampusCardContract.businessCode(root)) {
            "401" -> true
            "200" -> false
            else -> CampusCardContract.isAuthFailureBody(root["message"].safeString())
        }
    }
}
