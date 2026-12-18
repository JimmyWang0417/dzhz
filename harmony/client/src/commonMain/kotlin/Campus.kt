package com.xjtu.toolbox.harmony

import com.xjtu.toolbox.lms.LMS_SITE_URL
import com.xjtu.toolbox.util.*
import kotlinx.serialization.json.*

fun interface Transport {
    /** null means GET, including an empty string means POST. */
    suspend fun request(url: String, form: String?): String
}

class Expired : Exception("登录态已失效"), com.xjtu.toolbox.error.SessionExpiredFailure

/** Avoid echoing HTML login pages or snippets of the user's data in errors. */
internal fun String.phoneResponse(service: String): JsonObject {
    if (trimStart().startsWith('<')) throw Expired()
    val root = runCatching { AppJson.parseToJsonElement(this).jsonObject }.getOrNull()
        ?: error("${service}返回的数据格式异常，请稍后重试")
    if (root["code"].safeInt() in setOf(401, 403)) throw Expired()
    return root
}

internal suspend fun Transport.lmsResponse(path: String, body: String?): JsonObject {
    val root = request("$LMS_SITE_URL/$path", body).phoneResponse("思源学堂")
    check(root["error"].safeString().isBlank() && root["errors"].isNull) {
        "思源学堂请求失败，请检查登录状态"
    }
    return root
}
