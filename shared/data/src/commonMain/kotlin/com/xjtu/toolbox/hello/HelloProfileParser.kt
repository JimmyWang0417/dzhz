package com.xjtu.toolbox.hello

import com.xjtu.toolbox.util.*
import com.xjtu.toolbox.auth.AuthExpiredException
import kotlinx.serialization.json.JsonObject

fun parseHelloProfile(body: String, siteName: String): HelloProfile {
    val json = body.safeParseJsonObject()
    val state = json.get("state")?.intValue
    if (state != 200) {
        val message = json.get("message")?.stringValue ?: "个人信息接口返回 state=$state"
        throw AuthExpiredException(siteName, message)
    }
    val data = json.obj("data") ?: throw RuntimeException("个人信息接口缺少 data")
    val stu = data.obj("studentBean") ?: throw RuntimeException("个人信息接口缺少 studentBean")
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
        fetchedAt = kotlin.time.Clock.System.now().toEpochMilliseconds(),
    )
    return profile
}

private fun JsonObject?.str(key: String): String =
    this?.get(key)?.takeIf { !it.isNull }?.stringValue.orEmpty()

private fun JsonObject?.int(key: String): Int =
    this?.get(key)?.takeIf { !it.isNull }?.runCatching { intValue }?.getOrNull() ?: 0

/**
 * 专业名带教务代码前缀，如 `0940数学与应用数学…`。展示时去掉纯数字前缀，
 * 匹配不到就原样返回——宁可多几个数字，也不要把正常专业名截断。
 */
private fun String.stripLeadingCode(): String =
    Regex("""^\d{4,}\s*""").replace(this, "").ifBlank { this }

object HelloProfileQuery {
    const val REFRESH_AFTER_MS = 12L * 60 * 60 * 1000L
    const val HTTPS_BASE = "https://${HelloLogin.BASE_HOST}"
    fun url(base: String) = "$base/yingxin/user/afterLogin?synAccessSource=pc"

    fun headers(base: String, token: String, systemType: String): Map<String, String> {
        if (token.isBlank() || token.any { it.isISOControl() } || systemType.any { it.isISOControl() })
            throw AuthExpiredException("个人信息系统", "缺少访问令牌")
        return mapOf(
            "access-token" to token, "access_token" to token, "systemtype" to systemType,
            "synAccessSource" to "pc", "Referer" to "$base/yingxin-pc/",
        )
    }
}
