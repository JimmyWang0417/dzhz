package com.xjtu.toolbox.officialservices

import com.xjtu.toolbox.auth.YwtbHeaders
import com.xjtu.toolbox.campus.l10n.CampusStrings
import com.xjtu.toolbox.util.AppJson
import kotlinx.io.IOException
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonObject

/** 缓存只保存提示类别。实时入口总是重新解析，并检查当前宿主的明文策略。 */
enum class OfficialServiceHint {
    WECHAT,
    CLEARTEXT;

    internal val warning: String
        get() = when (this) {
            WECHAT -> CampusStrings.current.officialHintWechat
            CLEARTEXT -> CampusStrings.current.officialHintCleartext
        }

    internal val previous: String
        get() = when (this) {
            WECHAT -> CampusStrings.current.officialHintWechatPrev
            CLEARTEXT -> CampusStrings.current.officialHintCleartextPrev
        }
}

data class OfficialServiceEntry(
    val id: String,
    val name: String,
    val url: String,
    val icon: String? = null,
    val department: String = "",
    val description: String = "",
    val contact: String = "",
    val clicks: Int = 0,
    /** 学校标成只能校内访问（`needLocalNetWork`）：校外要经 WebVPN 打开。 */
    val campusOnly: Boolean = false,
    val children: List<OfficialServiceEntry> = emptyList(),
    /** 只供离线详情提示，不能作为实时打开依据。 */
    val offlineHint: OfficialServiceHint? = null,
) {
    val isZone: Boolean get() = children.isNotEmpty()

    /** 搜索框按这几段匹配（拼音、首字母都能搜），见 [com.xjtu.toolbox.util.searchRanked]。 */
    val searchFields: List<String> get() = listOf(name, department)
}

data class OfficialServiceGroup(val name: String, val services: List<OfficialServiceEntry>)

/**
 * 一网通办官方服务目录的请求与响应约定。会话负责附加令牌以及失效后的重认证。
 */
object OfficialServicesQuery {
    const val CACHE_KEY = "superapp_services"
    const val URL = "https://ywtb.xjtu.edu.cn/portal-api/v1/service/list"
    const val BODY = "{}"
    const val CONTENT_TYPE = "application/json"
    /** 移动交大首页：宫格里没有的入口在那里自己找。 */
    const val ORIGIN = "https://superapp.xjtu.edu.cn"

    /** POST 请求头。会话重放时，学号与令牌应取自同一次认证。 */
    fun headers(subject: String? = null): Map<String, String> = buildMap {
        put("Accept", CONTENT_TYPE)
        put("Origin", ORIGIN)
        put("Referer", "$ORIGIN/")
        put(YwtbHeaders.TERMINAL, "h5")
        subject?.let { put(YwtbHeaders.SUBJECT, it) }
    }

    /** `{code, message, data: [{label, services: [...]}]}`；`code` 非 0 抛出服务端那句话。 */
    fun parse(raw: String): List<OfficialServiceGroup> {
        val root = try {
            AppJson.parseToJsonElement(raw) as? JsonObject
        } catch (_: IllegalArgumentException) {
            null
        } ?: throw IOException(CampusStrings.current.officialParseError)
        if (root.int("code") != 0) throw IOException(root.str("message").ifBlank { CampusStrings.current.officialLoadFailed })
        val groups = root["data"] as? JsonArray ?: return emptyList()
        return groups.mapNotNull { g ->
            val group = g as? JsonObject ?: return@mapNotNull null
            val services = (group["services"] as? JsonArray).orEmpty().mapNotNull { (it as? JsonObject)?.toService() }
            OfficialServiceGroup(group.str("label"), services).takeIf { it.name.isNotBlank() && services.isNotEmpty() }
        }.distinctBy { it.name }
    }

    private fun JsonObject.toService(): OfficialServiceEntry? {
        val name = str("serviceName")
        val children = ((get("aggregationServices") as? JsonObject)?.get("aggregationServiceList") as? JsonArray)
            .orEmpty()
            .mapNotNull { (it as? JsonObject)?.toChild() }
            // 与页面同一口径：名称、地址、访问方式都相同才算重复；共用地址的不同子服务都留着
            .distinctBy { Triple(it.name, it.url, it.campusOnly) }
        val url = str("serviceUrl").trim()
        // 既没有地址也没有子服务的条目点了也去不了哪儿
        if (name.isBlank() || (url.isEmpty() && children.isEmpty())) return null
        return OfficialServiceEntry(
            id = str("id").ifBlank { name },
            name = name,
            url = url,
            icon = str("iconUrl").ifBlank { str("servicePicUrl") }.ifBlank { null },
            department = str("serviceDepartmentName").ifBlank { str("serviceSource") },
            description = str("serviceDesc").trim(),
            contact = str("contactInformation").trim(),
            clicks = int("clickNum") ?: 0,
            campusOnly = bool("needLocalNetWork"),
            children = if (url.isEmpty()) children else emptyList(),
        )
    }

    /** 专区里的子服务字段是下划线命名，只有名称、地址和图标。 */
    private fun JsonObject.toChild(): OfficialServiceEntry? {
        val name = str("service_name")
        val url = str("service_url").trim()
        if (name.isBlank() || url.isEmpty()) return null
        return OfficialServiceEntry(
            id = str("serviceId").ifBlank { str("id") }.ifBlank { url },
            name = name,
            url = url,
            icon = str("service_icon").ifBlank { null },
            campusOnly = bool("needLocalNetWork"),
        )
    }

    private fun JsonObject.str(key: String): String = (get(key) as? JsonPrimitive)?.contentOrNull.orEmpty()

    private fun JsonObject.int(key: String): Int? = (get(key) as? JsonPrimitive)?.intOrNull

    private fun JsonObject.bool(key: String): Boolean = (get(key) as? JsonPrimitive)?.booleanOrNull == true
}
