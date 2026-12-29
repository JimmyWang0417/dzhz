package com.xjtu.toolbox.hello

import com.xjtu.toolbox.util.stringValue
import com.xjtu.toolbox.util.intValue
import com.xjtu.toolbox.util.isNull
import com.xjtu.toolbox.util.obj
import android.util.Log
import kotlinx.serialization.json.JsonObject
import com.xjtu.toolbox.auth.AuthExpiredException
import com.xjtu.toolbox.auth.SiteSession
import com.xjtu.toolbox.util.safeParseJsonObject
import okhttp3.Request

/**
 * hello.xjtu.edu.cn（迎新系统）个人信息接口。
 *
 * 鉴权不走 cookie：登录落地 URL 上的 JWT 要同时放进 `access-token` 与 `access_token`
 * 两个头（抓包里浏览器就是两个都发，服务端读哪个没验证过，照抄最稳），外加
 * `systemtype` 与 `synAccessSource`。
 */
class HelloApi(private val site: SiteSession) {

    private fun api(path: String): Request.Builder {
        val token = site.localToken["access_token"].orEmpty()
        if (token.isBlank()) {
            Log.w(TAG, "no access_token; site=${site.siteKey}@${System.identityHashCode(site)} keys=${site.localToken.keys} hasLogin=${site.hasLogin}")
            throw AuthExpiredException(site.siteName, "缺少访问令牌") // l10n-ignore
        }
        return Request.Builder()
            .url("${HelloLogin.BASE_URL}$path?synAccessSource=pc")
            .header("access-token", token)
            .header("access_token", token)
            .header("systemtype", site.localToken["system_type"] ?: "yingxin_student_pc")
            .header("synAccessSource", "pc")
            .header("Referer", "${HelloLogin.BASE_URL}/yingxin-pc/")
    }

    /** 拉取学生档案。失败抛异常，由调用方决定是否退回缓存。 */
    suspend fun getProfile(): HelloProfile {
        val body = site.executeWithReAuth(api("/yingxin/user/afterLogin").get().build())
            .use { it.body.string() }

        val json = body.safeParseJsonObject()
        val state = json.get("state")?.intValue
        if (state != 200) {
            val message = json.get("message")?.stringValue ?: "个人信息接口返回 state=$state" // l10n-ignore
            throw AuthExpiredException(site.siteName, message)
        }
        val data = json.obj("data") ?: throw RuntimeException("个人信息接口缺少 data") // l10n-ignore
        val stu = data.obj("studentBean") ?: throw RuntimeException("个人信息接口缺少 studentBean") // l10n-ignore
        val teacher = stu.obj("teacherBean")

        val profile = HelloProfile(
            name = stu.str("name"),
            sno = stu.str("sno").ifBlank { stu.str("account") },
            sex = stu.int("sex"),
            birthdate = stu.str("birthdate"),
            grade = stu.int("grade"),
            campusName = stu.str("campusName"),
            academyName = stu.str("academyName"),
            departmentName = stu.str("departmentName"),
            professionName = stu.str("professionName").stripLeadingCode(),
            className = stu.str("className"),
            schoolingLen = stu.int("schoolingLen"),
            enterSchoolDate = stu.str("enterSchoolDate"),
            cardId = stu.str("cardId"),
            pictureUrl = data.str("studentPictureUrl"),
            classTeacherName = teacher.str("classTeaName"),
            classTeacherPhone = teacher.str("classTeaPhone"),
            counselorName = teacher.str("counselorName"),
            counselorPhone = teacher.str("counselorPhone"),
            counselorOffice = teacher.str("counselorOffLoca"),
            fetchedAt = System.currentTimeMillis(),
        )
        Log.d(TAG, "getProfile ok: ${profile.name.take(1)}** ${profile.departmentName} ${profile.className}")
        return profile
    }

    private companion object {
        private const val TAG = "HelloApi"

        fun JsonObject?.str(key: String): String =
            this?.get(key)?.takeIf { !it.isNull }?.stringValue.orEmpty()

        fun JsonObject?.int(key: String): Int =
            this?.get(key)?.takeIf { !it.isNull }?.runCatching { intValue }?.getOrNull() ?: 0

        /**
         * 专业名带教务代码前缀，如 `0940数学与应用数学…`。展示时去掉纯数字前缀，
         * 匹配不到就原样返回——宁可多几个数字，也不要把正常专业名截断。
         */
        fun String.stripLeadingCode(): String =
            Regex("""^\d{4,}\s*""").replace(this, "").ifBlank { this }
    }
}
