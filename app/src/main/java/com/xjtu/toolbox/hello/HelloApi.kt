package com.xjtu.toolbox.hello

import com.xjtu.toolbox.auth.SiteSession
import okhttp3.Request

/**
 * hello.xjtu.edu.cn（迎新系统）个人信息接口。
 *
 * 鉴权不走 cookie：登录落地 URL 上的 JWT 要同时放进 `access-token` 与 `access_token`
 * 两个头（抓包里浏览器就是两个都发，服务端读哪个没验证过，照抄最稳），外加
 * `systemtype` 与 `synAccessSource`。
 */
class HelloApi(private val site: SiteSession) {

    /** 拉取学生档案。失败抛异常，由调用方决定是否退回缓存。 */
    suspend fun getProfile(): HelloProfile {
        val headers = HelloProfileQuery.headers(HelloLogin.BASE_URL, site.localToken["access_token"].orEmpty(),
            site.localToken["system_type"] ?: "yingxin_student_pc")
        val request = Request.Builder().url(HelloProfileQuery.url(HelloLogin.BASE_URL)).apply {
            headers.forEach { (key, value) -> header(key, value) }
        }.get().build()
        val body = site.executeWithReAuth(request).use { it.body.string() }
        return parseHelloProfile(body, site.siteName)
    }
}
