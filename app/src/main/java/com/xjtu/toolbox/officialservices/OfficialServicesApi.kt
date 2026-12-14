package com.xjtu.toolbox.officialservices

import com.xjtu.toolbox.auth.SiteSession
import com.xjtu.toolbox.util.AppJson
import com.xjtu.toolbox.util.safeParseJsonObject
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonObject
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.io.IOException
import java.util.Base64

/**
 * 官方服务的一项服务。[url] 为空的是「专区」，点开看 [children]。
 * 地址原样保留：打开时由内置浏览器带着统一认证的 TGC 进去（登录态有效时免密），登录与回调全由网页自己完成。
 */
data class OfficialService(
    val id: String,
    val name: String,
    val url: String,
    val icon: String? = null,
    val department: String = "",
    val description: String = "",
    val contact: String = "",
    val pinyin: String = "",
    val clicks: Int = 0,
    /** 学校标成只能校内访问（`needLocalNetWork`）：校外要经 WebVPN 打开。 */
    val campusOnly: Boolean = false,
    val children: List<OfficialService> = emptyList(),
) {
    val isZone: Boolean get() = children.isNotEmpty()

    /** 内置浏览器打不开时的原因（点开前先在详情里给用户看）；能打开为 null。见 [officialOpenIssue]。 */
    val openIssue: String? get() = if (isZone) null else officialOpenIssue(url)

    fun matches(query: String): Boolean {
        val q = query.trim()
        if (q.isEmpty()) return true
        val compact = q.replace(" ", "").lowercase()
        return name.contains(q, ignoreCase = true) || department.contains(q, ignoreCase = true) ||
            pinyin.lowercase().contains(compact)
    }
}

data class OfficialCategory(val name: String, val services: List<OfficialService>)

/**
 * 清单里有两类入口在内置浏览器里走不通，点开前要先告诉用户：
 * - 微信小程序桥（一网通办 `dataService/H5/wechart`、`servicewechat.com`）：只能在微信里打开；
 * - 最终落到**不许明文的 http** 地址（开放平台授权链接看它的 `redirectUri`）：WebView 会直接拦下。
 *   许不许明文直接问系统（[cleartextAllowed]，默认按 `network_security_config.xml` 回答），不在这里另抄一份白名单。
 */
internal fun officialOpenIssue(
    url: String,
    cleartextAllowed: (host: String) -> Boolean = ::platformCleartextAllowed,
): String? {
    val u = url.trim().toHttpUrlOrNull() ?: return null
    if ((u.host == "ywtb.xjtu.edu.cn" && u.encodedPath.startsWith("/dataService/H5/wechart")) || u.host.endsWith("servicewechat.com")) {
        return "这是微信小程序入口，内置浏览器打不开，请在微信里使用。"
    }
    val landing = (u.queryParameter("redirectUri") ?: u.queryParameter("redirect_uri"))?.trim()?.toHttpUrlOrNull() ?: u
    if (landing.scheme == "http" && !cleartextAllowed(landing.host)) {
        return "这个服务最后会跳到不受信任的明文（http）地址，内置浏览器出于安全不会打开，请改用学校官方 App。"
    }
    return null
}

/** 本 App 的网络安全配置许不许对 [host] 发明文请求（WebView 也按它拦）。 */
private fun platformCleartextAllowed(host: String): Boolean =
    android.security.NetworkSecurityPolicy.getInstance().isCleartextTrafficPermitted(host)

/**
 * 官方服务的目录接口：一网通办 `portal-api`，认 CAS 签发的 `x-id-token`（由 [com.xjtu.toolbox.auth.YwtbSession] 注入）。
 * 与 6.3.0「移动交大」同一套：走 [SiteSession.executeWithReAuth]，令牌失效时自动重登一网通办再重放。
 */
class OfficialServicesApi(private val site: SiteSession) {

    /**
     * 原始响应：调用方原样缓存，下次打开先解析缓存。
     * [accountEpoch] 是发起时的账号代数：重认证与重放都绑在发起账号上，中途切号抛 [com.xjtu.toolbox.auth.AccountSwitchedException]，
     * 不会拿新账号的令牌配旧账号的学号重放。
     */
    suspend fun fetchRaw(accountEpoch: Long): String {
        val request = Request.Builder()
            .url(LIST_URL)
            .header("Accept", "application/json")
            .header("Origin", ORIGIN)
            .header("Referer", "$ORIGIN/")
            .header("x-terminal-info", "h5")
            .apply {
                // 官方 H5 带学号（id_token 的 sub）。发送前 YwtbSession.decorateRequest 会用实际附上的令牌重写它，
                // 两个身份头始终出自同一份令牌（重放时也一样）
                site.localToken["id_token"]?.let { idTokenSub(it) }?.let { header("x-user-name", it) }
            }
            .post("{}".toRequestBody(JSON_TYPE))
            .build()
        val response = site.executeWithReAuth(request, accountEpoch = accountEpoch)
        return withContext(Dispatchers.IO) {
            response.use {
                val body = it.body?.string().orEmpty()
                if (!it.isSuccessful) throw IOException("服务列表加载失败（HTTP ${it.code}）")
                body
            }
        }
    }

    companion object {
        /** DataCache 里原始响应的键：沿用 6.3.0「移动交大」的键，升级上来的用户进门就有上次的清单。 */
        const val CACHE_KEY = "superapp_services"
        private const val ORIGIN = "https://superapp.xjtu.edu.cn"
        private const val LIST_URL = "https://ywtb.xjtu.edu.cn/portal-api/v1/service/list"
        private val JSON_TYPE = "application/json".toMediaType()

        /** id_token 的 sub claim（学号）；解不出来返回 null——不带学号也能拉，只是官方 H5 少一栏。 */
        private fun idTokenSub(token: String): String? = runCatching {
            val payload = token.split(".").getOrNull(1) ?: return@runCatching null
            val json = String(Base64.getUrlDecoder().decode(payload.padEnd((payload.length + 3) / 4 * 4, '=')))
            (json.safeParseJsonObject()["sub"] as? JsonPrimitive)?.content
        }.getOrNull()

        /** `{code, message, data: [{label, services: [...]}]}`；`code` 非 0 抛出服务端那句话。 */
        fun parse(raw: String): List<OfficialCategory> {
            val root = AppJson.parseToJsonElement(raw).jsonObject
            if (root.int("code") != 0) throw IOException(root.str("message").ifBlank { "服务列表加载失败" })
            val groups = root["data"] as? JsonArray ?: return emptyList()
            return groups.mapNotNull { g ->
                val group = g as? JsonObject ?: return@mapNotNull null
                val services = (group["services"] as? JsonArray).orEmpty().mapNotNull { (it as? JsonObject)?.toService() }
                OfficialCategory(group.str("label"), services).takeIf { it.name.isNotBlank() && services.isNotEmpty() }
            }.distinctBy { it.name }
        }

        private fun JsonObject.toService(): OfficialService? {
            val name = str("serviceName")
            val children = ((get("aggregationServices") as? JsonObject)?.get("aggregationServiceList") as? JsonArray)
                .orEmpty()
                .mapNotNull { (it as? JsonObject)?.toChild() }
                // 与页面同一口径：名称、地址、访问方式都相同才算重复；共用地址的不同子服务都留着
                .distinctBy { Triple(it.name, it.url, it.campusOnly) }
            val url = str("serviceUrl").trim()
            // 既没有地址也没有子服务的条目点了也去不了哪儿
            if (name.isBlank() || (url.isEmpty() && children.isEmpty())) return null
            return OfficialService(
                id = str("id").ifBlank { name },
                name = name,
                url = url,
                icon = str("iconUrl").ifBlank { str("servicePicUrl") }.ifBlank { null },
                department = str("serviceDepartmentName").ifBlank { str("serviceSource") },
                description = str("serviceDesc").trim(),
                contact = str("contactInformation").trim(),
                pinyin = str("servicePinYin"),
                clicks = int("clickNum") ?: 0,
                campusOnly = bool("needLocalNetWork"),
                children = if (url.isEmpty()) children else emptyList(),
            )
        }

        /** 专区里的子服务字段是下划线命名，只有名称、地址和图标。 */
        private fun JsonObject.toChild(): OfficialService? {
            val name = str("service_name")
            val url = str("service_url").trim()
            if (name.isBlank() || url.isEmpty()) return null
            return OfficialService(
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
}