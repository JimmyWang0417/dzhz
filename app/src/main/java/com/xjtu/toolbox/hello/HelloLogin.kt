package com.xjtu.toolbox.hello

import android.util.Log
import com.xjtu.toolbox.auth.XJTULogin
import com.xjtu.toolbox.util.redactUrl
import okhttp3.OkHttpClient
import okhttp3.Response

/**
 * 迎新/个人信息系统（hello.xjtu.edu.cn）登录。
 *
 * 认证链路与 jwapp 同构（org.xjtu 开放平台 OAuth，appId=966），
 * 依据 `hello.xjtu.edu.cn_Archive [26-08-01 00-39-40].har` 逐跳核实：
 * ```
 * 302 org.xjtu.edu.cn/openplatform/oauth/authorize?appId=966&redirectUri=…/yingxin/login/xjtu/oauth/pc
 * 302 → login.xjtu.edu.cn/cas/oauth2.0/authorize?client_id=966&…
 * 302 → cas/login?service=…（已登录则直接带 ST 往下走）
 * 302 → org.xjtu.edu.cn/openplatform/oauth/authorizesw?…&code=OC-…
 * 302 → hello.xjtu.edu.cn/yingxin/login/xjtu/oauth/pc?code=SW-OC-…
 * 302 → hello.xjtu.edu.cn/yingxin-pc/?uuid=…&token=eyJhbGciOiJIUzI1NiJ9.…
 * ```
 *
 * **会话凭据是最后那个 URL 上的 `token`（JWT），不是 cookie。**
 * 后续接口靠请求头携带（见 [HelloApi]），所以这里必须把它从落地 URL 上取下来。
 */
class HelloLogin(
    session: OkHttpClient? = null,
    visitorId: String? = null,
    cachedRsaKey: String? = null,
) : XJTULogin(LOGIN_URL, session, visitorId, cachedRsaKey) {

    /**
     * 落地 URL 上的 JWT，后续所有接口调用的凭据。在 [postLogin] 里从**实际落地的那一跳**上取。
     *
     * 不能读 [finalUrl]：那是入口页打开时停下的地址，只有统一认证还记着登录（免密直达）时才是落地页；
     * 要输密码 / 验证码的那次，它停在统一认证的登录表单上，取出来是空的——站点被记成已登录、
     * 却没有令牌，之后拉档案一直「缺少访问令牌」，直到别处触发重登。
     */
    var accessToken: String = ""
        private set

    /** JWT payload 里的 systemType，接口要求原样回传到 `systemtype` 头。 */
    val systemType: String
        get() = parseSystemType(accessToken)

    override fun postLogin(response: Response) {
        val landed = response.request.url
        // 落地 URL 上带着 JWT，日志里只能写脱敏后的
        Log.d(TAG, "postLogin: finalUrl=${landed.redactUrl()}")
        // 走 WebVPN 时域名段是 AES 密文，明文 host 不出现——统一用 isAtTargetSite 判断，
        // 别再用 contains("hello.xjtu.edu.cn")（iclassface 就栽在这个写法上）。
        if (!com.xjtu.toolbox.webvpn.WebVpnUtil.isAtTargetSite(landed.toString(), BASE_HOST)) {
            throw RuntimeException("个人信息系统登录回调异常")
        }
        val token = landed.queryParameter("token")
        if (token.isNullOrBlank()) {
            throw RuntimeException("个人信息系统未返回访问令牌")
        }
        accessToken = token
        Log.d(TAG, "postLogin: token present on landing url")
    }

    companion object {
        private const val TAG = "HelloLogin"

        const val BASE_HOST = "hello.xjtu.edu.cn"
        const val BASE_URL = "http://$BASE_HOST"

        /** 学生端；教师端是 yingxin_teacher_pc，本 App 只服务学生。 */
        private const val DEFAULT_SYSTEM_TYPE = "yingxin_student_pc"

        /** 回调地址必须是 https：统一认证给 966 登记的只有 https 那个，带 http 去会被拒成「Application Not Authorized」。 */
        const val LOGIN_URL =
            "https://org.xjtu.edu.cn/openplatform/oauth/authorize" +
                "?appId=966" +
                "&redirectUri=https://hello.xjtu.edu.cn/yingxin/login/xjtu/oauth/pc" +
                "&responseType=code&scope=user_info&state=pc"

        /**
         * 从 JWT payload 取 systemType。解析失败一律退回学生端——这个头只影响服务端
         * 选哪套业务视图，猜错了最多是拿不到数据，不会造成越权。
         */
        private fun parseSystemType(jwt: String): String = runCatching {
            val payload = jwt.split(".").getOrNull(1) ?: return@runCatching DEFAULT_SYSTEM_TYPE
            val padded = payload + "=".repeat((4 - payload.length % 4) % 4)
            val json = String(android.util.Base64.decode(padded, android.util.Base64.URL_SAFE or android.util.Base64.NO_WRAP))
            Regex(""""systemType"\s*:\s*"([^"]+)"""").find(json)?.groupValues?.get(1) ?: DEFAULT_SYSTEM_TYPE
        }.getOrDefault(DEFAULT_SYSTEM_TYPE)
    }
}
