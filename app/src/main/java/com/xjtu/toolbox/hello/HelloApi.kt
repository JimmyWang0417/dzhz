package com.xjtu.toolbox.hello

import com.xjtu.toolbox.auth.SiteSession
import okhttp3.Request

/** hello.xjtu.edu.cn（迎新系统）的个人信息。请求头和解析与 iOS 同一份，见 [HelloProfileQuery]、[parseHelloProfile]。 */
class HelloApi(private val site: SiteSession) {
    /** 失败抛异常，由调用方决定是否退回缓存。 */
    suspend fun getProfile(): HelloProfile {
        val headers = HelloProfileQuery.headers(
            HelloLogin.BASE_URL, site.localToken["access_token"].orEmpty(), site.localToken["system_type"] ?: "yingxin_student_pc",
        )
        val request = Request.Builder().url(HelloProfileQuery.url(HelloLogin.BASE_URL))
            .apply { headers.forEach { (name, value) -> header(name, value) } }.build()
        return site.executeWithReAuth(request).use { parseHelloProfile(it.body.string(), site.siteName) }
    }
}
