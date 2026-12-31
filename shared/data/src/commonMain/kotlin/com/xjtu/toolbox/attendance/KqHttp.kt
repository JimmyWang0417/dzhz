package com.xjtu.toolbox.attendance

import com.xjtu.toolbox.auth.read
import com.xjtu.toolbox.auth.SiteRules
import com.xjtu.toolbox.auth.SiteChannel
import com.xjtu.toolbox.auth.CasRequest
import com.xjtu.toolbox.shared.data.l10n.SharedDataStrings
import kotlinx.serialization.json.put
import kotlinx.serialization.json.buildJsonObject
import com.xjtu.toolbox.util.stringValue
import com.xjtu.toolbox.util.intValue
import com.xjtu.toolbox.util.longValue
import com.xjtu.toolbox.util.booleanValue
import com.xjtu.toolbox.util.isNull
import com.xjtu.toolbox.util.isObject
import com.xjtu.toolbox.util.isArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.coroutines.delay
import com.xjtu.toolbox.platform.Log
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import com.xjtu.toolbox.auth.AuthExpiredException
import com.xjtu.toolbox.error.UserFacingFailure
import com.xjtu.toolbox.util.safeParseJsonObject
import kotlinx.io.IOException

/** 考勤请求的共同底子（发送、重试、常见字段读取）。 */
internal object KqHttp {
    private const val TAG = "KqHttp"

    suspend fun execute(site: SiteChannel, endpoint: AttendanceRead, jsonBody: String? = null): JsonObject {
        var lastError: Exception? = null
        require(endpoint.paged == (jsonBody != null))
        val attempts = 3
        repeat(attempts) { attempt ->
            if (attempt > 0) delay(if (attempt == 1) 600L else 1500L)
            try {
                // 本科和研究生是两套域名，登录后才知道是哪一套
                if (site.token(SiteRules.ATTENDANCE_BASE) == null) site.ensureLogin()
                val base = site.token(SiteRules.ATTENDANCE_BASE) ?: AttendanceLogin.BASE_URL
                val reply = site.read(CasRequest(base + endpoint.path, json = jsonBody))
                val code = reply.code
                val body = reply.text
                if (code in 500..599 || body.isBlank()) {
                    lastError = RuntimeException(SharedDataStrings.current.attendanceHttpAbnormal(code))
                    return@repeat
                }
                return parseResponse(site.siteName, code, body)
            } catch (e: AuthExpiredException) {
                throw e
            } catch (e: IOException) {
                // 取消短信验证、登录冷却、密码失效、切了账号这类不是网络抖动：重试只会再弹一次验证或白等
                if (e is UserFacingFailure) throw e
                Log.w(TAG, "REQUEST ${endpoint.logPath} attempt ${attempt + 1} failed")
                lastError = e
            }
        }
        throw lastError ?: RuntimeException(SharedDataStrings.current.attendanceRequestFailed)
    }

    private fun parseResponse(siteName: String, code: Int, body: String): JsonObject {
        val json = body.safeParseJsonObject()
        val apiCode = json.get("code")?.takeIf { !it.isNull }?.let {
            try { it.intValue } catch (_: Exception) { null }
        }
        // executeWithReAuth 已按站点规则处理过期并重放；这里只兜底 peek 漏掉的 4001。
        if (apiCode == 4001) throw AuthExpiredException(siteName)
        if (apiCode != null && apiCode != 0) {
            val msg = json.get("message")?.takeIf { !it.isNull }?.stringValue
                ?.ifBlank { null } ?: SharedDataStrings.current.attendanceApiCodeError(apiCode)
            throw RuntimeException(msg)
        }
        if (code in 200..299) return json
        throw RuntimeException(SharedDataStrings.current.attendanceApiRequestFailed(code))
    }

    fun first(obj: JsonObject, vararg keys: String): JsonElement? =
        keys.firstNotNullOfOrNull { key ->
            obj.get(key)?.takeIf { !it.isNull }
        }

    fun str(obj: JsonObject, vararg keys: String): String {
        val el = first(obj, *keys) ?: return ""
        return try { el.stringValue } catch (_: Exception) { "" }
    }

    fun int(obj: JsonObject, vararg keys: String): Int {
        val el = first(obj, *keys) ?: return 0
        return try { el.intValue } catch (_: Exception) {
            el.stringValue.trim().toDoubleOrNull()?.toInt() ?: 0
        }
    }

    fun long(obj: JsonObject, vararg keys: String): Long {
        val el = first(obj, *keys) ?: return 0L
        return try { el.longValue } catch (_: Exception) {
            el.stringValue.trim().toDoubleOrNull()?.toLong() ?: 0L
        }
    }

    fun bool(obj: JsonObject, vararg keys: String): Boolean {
        val el = first(obj, *keys) ?: return false
        return try { el.booleanValue } catch (_: Exception) {
            el.stringValue.trim().lowercase() in setOf("1", "true", "yes", "y")
        }
    }

    fun obj(el: JsonElement?): JsonObject? =
        if (el != null && !el.isNull && el.isObject) el.jsonObject else null

    fun rows(el: JsonElement?): List<JsonObject> {
        if (el == null || el.isNull) return emptyList()
        if (el.isArray) {
            return el.jsonArray.mapNotNull { obj(it) }
        }
        val o = obj(el) ?: return emptyList()
        for (key in listOf("rows", "records", "list", "items", "content")) {
            val child = o.get(key)
            if (child != null && child.isArray) {
                return child.jsonArray.mapNotNull { obj(it) }
            }
        }
        return emptyList()
    }

    fun dataObject(root: JsonObject): JsonObject = obj(root.get("data")) ?: root

    fun pagePayload(data: JsonObject, pageNum: Int = 1, pageSize: Int = 500): JsonObject =
        buildJsonObject {
            put("pageNum", pageNum.coerceAtLeast(1))
            put("pageSize", pageSize.coerceIn(1, 500))
            put("data", data)
        }

    /** 分页响应里的 `data.total`，取不到时返回 0（调用方据此判断是否还有下一页）。 */
    fun total(root: JsonObject): Int {
        val data = obj(root.get("data")) ?: return 0
        return int(data, "total", "totalCount", "count")
    }
}