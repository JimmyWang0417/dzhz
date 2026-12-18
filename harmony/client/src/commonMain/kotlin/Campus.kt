package com.xjtu.toolbox.harmony

import com.xjtu.toolbox.lms.LMS_SITE_URL
import com.xjtu.toolbox.lms.parseLmsResponse
import kotlinx.serialization.json.*

fun interface Transport {
    /** null means GET, including an empty string means POST. */
    suspend fun request(url: String, form: String?): String
}

class Expired : Exception("登录态已失效"), com.xjtu.toolbox.error.SessionExpiredFailure

internal suspend fun Transport.lmsResponse(path: String, body: String?): JsonObject =
    parseLmsResponse(request("$LMS_SITE_URL/$path", body), expired = { throw Expired() }) { error(it) }
