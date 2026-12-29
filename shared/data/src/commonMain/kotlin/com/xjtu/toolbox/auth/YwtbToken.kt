// l10n-ignore-file
package com.xjtu.toolbox.auth

import com.xjtu.toolbox.util.safeParseJsonObject
import kotlin.io.encoding.Base64
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.contentOrNull

/** 可选的门户请求头，不能替代令牌本身的鉴权校验。 */
object YwtbToken {
    internal const val HEADER = YwtbHeaders.ID_TOKEN
    internal const val SUBJECT_HEADER = YwtbHeaders.SUBJECT

    fun subject(token: String): String? = runCatching {
        val payload = token.split('.').getOrNull(1) ?: return null
        val json = Base64.UrlSafe.decode(payload.padEnd((payload.length + 3) / 4 * 4, '='))
            .decodeToString(throwOnInvalidSequence = true).safeParseJsonObject()
        (json["sub"] as? JsonPrimitive)?.takeIf { it.isString }?.contentOrNull
            ?.takeIf { it.isNotBlank() && it.all { c -> c in '!'..'~' } }
    }.getOrNull()

    fun expired(body: String): Boolean {
        val root = try { body.safeParseJsonObject() } catch (_: Exception) { return false }
        val code = (root["code"] as? JsonPrimitive)?.intOrNull
        if (code == 0) return false
        if (code == -1001 || code == 401) return true
        // 消息、事务、预约几家后端共用这个令牌，说明写在 message 还是 msg 里不一样
        return listOf("message", "msg").mapNotNull { (root[it] as? JsonPrimitive)?.contentOrNull }
            .any { "未登录" in it || "登录过期" in it }
    }
}
