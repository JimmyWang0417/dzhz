package com.xjtu.toolbox.lms

import com.xjtu.toolbox.util.safeInt
import com.xjtu.toolbox.util.safeStringOrNull
import kotlinx.serialization.json.JsonObject

/** 只读学堂首页 globalData 的标量，不执行页面脚本。 */
internal object LmsIndexProfile {
    const val PATH = "user/index"

    const val PROFILE = "api/profile"

    // 新版首页可能只给组织信息。仅缺少用户 ID 时使用个人资料补齐。
    suspend fun resolve(page: String, profile: suspend () -> JsonObject?): LmsUserInfo {
        val info = parse(page)
        if (info.id != 0) return info
        val fallback = profile() ?: return info
        return info.copy(id = fallback["id"].safeInt(), name = fallback["name"].safeStringOrNull() ?: info.name)
    }

    fun parse(page: String): LmsUserInfo {
        val userBlock = extractJsBlock(page, "user", "dept")
        val deptBlock = extractJsBlock(page, "dept", "locale")

        return LmsUserInfo(
            id = extractJsKeyValue(userBlock, "id")?.toIntOrNull() ?: 0,
            name = extractJsKeyValue(userBlock, "name") ?: "",
            userNo = extractJsKeyValue(userBlock, "userNo") ?: "",
            orgId = extractJsKeyValue(userBlock, "orgId")?.toIntOrNull() ?: 0,
            mobile = extractJsKeyValue(userBlock, "mobile") ?: "",
            orgName = extractJsKeyValue(userBlock, "orgName") ?: "",
            orgCode = extractJsKeyValue(userBlock, "orgCode") ?: "",
            role = extractJsKeyValue(userBlock, "role") ?: "",
            hasAiAbility = extractJsKeyValue(userBlock, "hasAiAbility") == "true",
            dept = LmsDepartment(
                id = extractJsKeyValue(deptBlock, "id")?.toIntOrNull() ?: 0,
                name = extractJsKeyValue(deptBlock, "name") ?: "",
                code = extractJsKeyValue(deptBlock, "code") ?: ""
            )
        )
    }

    // ── JavaScript 解析工具 ──────────────

    /**
     * 从 HTML 页面中提取 globalData 的 JS 对象块
     * 例如: user: { id: 123, name: "张三" }, dept: { ... }
     */
    private fun extractJsBlock(page: String, key: String, nextKey: String): String {
        val pattern = Regex(
            """${Regex.escape(key)}\s*:\s*\{(.*?)\}\s*,\s*${Regex.escape(nextKey)}\s*:""",
            RegexOption.DOT_MATCHES_ALL
        )
        return pattern.find(page)?.groups?.get(1)?.value ?: ""
    }

    /**
     * 从 JS 对象块中提取键值对
     */
    private fun extractJsKeyValue(block: String, key: String): String? {
        if (block.isEmpty()) return null
        val pattern = Regex(
            """${Regex.escape(key)}\s*:\s*("(?:\\.|[^"])*"|true|false|null|None|-?\d+(?:\.\d+)?)"""
        )
        val match = pattern.find(block) ?: return null
        return parseJsScalar(match.groups[1]!!.value)
    }

    private fun parseJsScalar(raw: String): String? {
        val value = raw.trim()
        if (value.startsWith("\"") && value.endsWith("\"")) {
            return value.substring(1, value.length - 1)
                .replace("\\\"", "\"")
                .replace("\\\\", "\\")
        }
        if (value == "null" || value == "None") return null
        return value  // true/false/numbers as string
    }
}
