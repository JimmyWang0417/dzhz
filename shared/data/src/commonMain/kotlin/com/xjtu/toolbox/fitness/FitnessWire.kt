package com.xjtu.toolbox.fitness

import com.xjtu.toolbox.auth.CasRequest
import com.xjtu.toolbox.auth.casAesCbc128
import com.xjtu.toolbox.auth.casAtSite
import com.xjtu.toolbox.auth.casMd5
import com.xjtu.toolbox.platform.secureRandomInt
import com.xjtu.toolbox.util.*
import io.ktor.http.URLBuilder
import io.ktor.http.URLProtocol
import io.ktor.http.Url
import io.ktor.http.encodedPath
import io.ktor.http.takeFrom
import kotlinx.serialization.json.*
import kotlin.io.encoding.Base64
import kotlin.time.Clock

data class FitnessLaunch(
    val session: LinkedHashMap<String, Any>,
    val referer: String,
    val userType: String = "2",
    val loginType: String = "4",
)

/** 学校网关故障不表示登录失效，也不保存成服务永久关闭。 */
class FitnessServiceUnavailableException(val statusCode: Int) :
    kotlinx.io.IOException("学校体测服务暂不可用，请过段时间再试。"), com.xjtu.toolbox.error.UserFacingFailure

/**
 * 体测 H5 v3 合同：回调参数在 URL hash 里，业务请求把字段 AES 加密后 POST 到 `/v3/api.php`。
 * 字段、密钥、签名与学校移动端页面一致。
 */
internal object FitnessWire {
    const val TARGET_HOST = "tyxylp.xjtu.edu.cn"
    const val ORIGIN = "https://tyxylp.xjtu.edu.cn"
    const val LOGIN_URL =
        "https://tyxylp.xjtu.edu.cn/bdlp_h5_fitness_test/public/index.php/index/login/xjtuLogin"
    const val API_V3 = "https://tyxylp.xjtu.edu.cn/v3/api.php"
    const val USER_INFO_URL = "$API_V3/WpLogin/UserInfo"
    const val H5_HOME_URL =
        "https://tyxylp.xjtu.edu.cn/bdlp_h5_fitness_test/view/h5xajt/#/pages/index/index"
    const val LEGACY_API_ROOT =
        "https://tyxylp.xjtu.edu.cn/bdlp_h5_fitness_test/public/index.php/index"

    val AES_KEY = "Wet2C8d34f62ndi3".encodeToByteArray()
    val AES_IV = "K6iv85jBD8jgf32D".encodeToByteArray()
    private val ENCODED_SEPARATOR = Regex("%(?:2f|5c)", RegexOption.IGNORE_CASE)
    const val SIGN_SALT = "rDJiNB9j7vD2"

    val REQUIRED_LAUNCH_FIELDS = listOf(
        "uid", "token", "school_id", "term_id", "student_num", "card_id", "user_type",
    )
    val SESSION_FIELDS = listOf(
        "uid", "token", "school_id", "term_id", "student_num", "card_id", "nonce",
    )
    val ROLE_BY_USER_TYPE = mapOf("1" to 2, "2" to 1, "3" to 3)

    fun requestNonce() = secureRandomInt(1_000_000).toString().padStart(6, '0')
    fun timestamp() = Clock.System.now().epochSeconds

    fun isFitnessCallback(url: String): Boolean =
        casAtSite(url, TARGET_HOST)

    fun extractLaunch(url: String): FitnessLaunch {
        if (!isFitnessCallback(url)) {
            throw RuntimeException("体测登录回调异常")
        }
        val hash = url.indexOf('#')
        if (hash < 0) throw RuntimeException("体测登录回调缺少会话参数")
        val fragment = url.substring(hash + 1)
        val q = fragment.indexOf('?')
        if (q < 0) throw RuntimeException("体测登录回调缺少会话参数")
        val fragmentPath = fragment.substring(0, q)
        val params = parseQuery(fragment.substring(q + 1))
        if (REQUIRED_LAUNCH_FIELDS.any { params[it].isNullOrBlank() }) {
            throw RuntimeException("体测登录回调缺少会话参数")
        }
        val role = ROLE_BY_USER_TYPE[params.getValue("user_type")]
            ?: throw RuntimeException("体测登录回调用户类型异常")
        val session = linkedMapOf<String, Any>()
        SESSION_FIELDS.forEach { key ->
            params[key]?.takeIf { it.isNotBlank() }?.let { session[key] = it }
        }
        session["ostype"] = "5"
        session["role"] = role
        val base = url.substring(0, hash).substringBefore('?')
        return FitnessLaunch(
            session,
            referer = "$base#$fragmentPath",
            userType = params.getValue("user_type"),
            loginType = params["login_type"]?.ifBlank { null } ?: "4",
        )
    }

    /**
     * legacy PHP 接口（学年列表、成绩）要先用 token 在 `Index/checkLogin` 建立 PHP 会话，
     * 否则一律回「登录信息失效」。签名同 v3，但不含 term_id、id。
     */
    fun checkLoginRequest(tokens: Map<String, String>): CasRequest? {
        val fields = linkedMapOf(
            "timestamp" to timestamp().toString(),
            "nonce" to requestNonce(),
            "course_id" to "0",
            "uid" to tokens["uid"].orEmpty(),
            "card_id" to tokens["card_id"].orEmpty(),
            "login_type" to (tokens["login_type"]?.ifBlank { null } ?: "4"),
            "type" to "1",
            "school_id" to tokens["school_id"].orEmpty(),
            "student_num" to tokens["student_num"].orEmpty(),
            "user_type" to (tokens["user_type"]?.ifBlank { null } ?: "2"),
            "token" to tokens["token"].orEmpty(),
        )
        if (fields["uid"].isNullOrBlank() || fields["token"].isNullOrBlank()) return null
        val sign = md5Hex(fields.keys.sorted().joinToString("") { "$it${fields[it]}" } + SIGN_SALT)
        val form = fields.toList() + listOf("sign" to sign, "term_id" to "", "id" to "")
        return formRequest("Index/checkLogin", form, legacy = true,
            referer = "$ORIGIN/bdlp_h5_fitness_test/view/fitness/homepage/year_fitness.html")
    }

    fun checkLoginResponse(code: Int, body: String): Boolean {
        checkNotServerError(code)
        return code in 200..299 &&
            runCatching { body.safeParseJsonObject() }.getOrNull()?.get("status")?.intValue == 1
    }

    /** legacy 接口说 PHP 会话没了（没建过或 token 过期）。 */
    fun isLegacySessionLost(body: String): Boolean = "登录信息失效" in body

    fun sessionFromTokens(tokens: Map<String, String>): LinkedHashMap<String, Any>? {
        val session = linkedMapOf<String, Any>()
        SESSION_FIELDS.forEach { key ->
            val value = tokens[key]?.takeIf { it.isNotBlank() } ?: return null
            session[key] = value
        }
        session["ostype"] = tokens["ostype"]?.ifBlank { "5" } ?: "5"
        session["role"] = tokens["role"]?.toIntOrNull() ?: return null
        return session
    }

    fun writeTokens(tokens: MutableMap<String, String>, launch: FitnessLaunch) {
        launch.session.forEach { (key, value) -> tokens[key] = value.toString() }
        tokens["referer_url"] = launch.referer
        tokens["user_type"] = launch.userType
        tokens["login_type"] = launch.loginType
    }

    fun buildApiPayload(
        session: Map<String, Any>,
        extra: Map<String, Any> = emptyMap(),
        timestamp: Long = timestamp(),
        nonce: String = requestNonce(),
    ): LinkedHashMap<String, Any> {
        val payload = linkedMapOf<String, Any>(
            "uid" to (session["uid"] ?: ""),
            "token" to (session["token"] ?: ""),
            "school_id" to (session["school_id"] ?: ""),
            "term_id" to (session["term_id"] ?: ""),
            "class_id" to 0,
            "student_num" to (session["student_num"] ?: ""),
            "card_id" to (session["card_id"] ?: ""),
            "timestamp" to timestamp,
            "version" to 1,
            "nonce" to nonce,
            "ostype" to 5,
        )
        session.forEach { (key, value) -> payload[key] = value }
        extra.forEach { (key, value) -> payload[key] = value }
        payload["timestamp"] = timestamp
        payload["nonce"] = nonce
        val source = payload.keys.sorted().joinToString("") { key -> "$key${payload[key]}" } + SIGN_SALT
        payload["sign"] = md5Hex(source)
        return payload
    }

    /**
     * RUN_SCORE is a signed webview launch, not a cookie-only PHP request. The legacy page
     * keeps that launch signature and adds its device fields and selected term afterwards.
     */
    internal fun buildRunScoreFields(
        tokens: Map<String, String>,
        extra: Map<String, String>,
        timestamp: Long = timestamp(),
        nonce: String = requestNonce(),
    ): Map<String, String> {
        val launch = linkedMapOf(
            "timestamp" to timestamp.toString(), "nonce" to nonce,
            "uid" to tokens["uid"].orEmpty(),
            "school_id" to tokens["school_id"].orEmpty(),
            "token" to tokens["token"].orEmpty(),
            "login_type" to (tokens["login_type"]?.ifBlank { null } ?: "4"),
            "user_type" to (tokens["user_type"]?.ifBlank { null } ?: "2"),
        )
        require(listOf("uid", "school_id", "token").all { !launch[it].isNullOrBlank() })
        launch["sign"] = md5Hex(launch.keys.sorted().joinToString("") { "$it${launch[it]}" } + SIGN_SALT)
        return launch + mapOf("mobileDeviceId" to "1", "ostype" to "1", "version" to "1") + extra
    }

    /** Only the school's own advertised modules can receive its launch credentials. */
    internal fun buildModuleUrl(tokens: Map<String, String>, rawUrl: String): String {
        val url = resolveFitnessLink(Url(ORIGIN), rawUrl) ?: error("学校功能地址无效")
        val path = url.encodedPath
        require(url.host == TARGET_HOST && url.port == 443 &&
            !ENCODED_SEPARATOR.containsMatchIn(path) &&
            (path.startsWith("/bdlp_h5_fitness_test/view/") || path.startsWith("/v3/index.php/"))) {
            "学校功能地址无法安全打开"
        }
        val fields = linkedMapOf(
            "timestamp" to timestamp().toString(),
            "nonce" to requestNonce(),
            "course_id" to "0", "uid" to tokens["uid"].orEmpty(),
            "card_id" to tokens["card_id"].orEmpty(), "login_type" to (tokens["login_type"] ?: "4"),
            "type" to "1", "school_id" to tokens["school_id"].orEmpty(),
            "student_num" to tokens["student_num"].orEmpty(), "user_type" to (tokens["user_type"] ?: "2"),
            "token" to tokens["token"].orEmpty(),
        )
        url.parameters.names().filter { it !in fields && it != "sign" }.forEach {
            fields[it] = url.parameters[it].orEmpty()
        }
        fields.entries.removeAll { it.value.isBlank() }
        require(listOf("uid", "school_id", "token").all { !fields[it].isNullOrBlank() })
        fields["sign"] = md5Hex(fields.keys.sorted().joinToString("") { "$it${fields[it]}" } + SIGN_SALT)
        return URLBuilder(url).apply {
            parameters.clear()
            fields.forEach { (key, value) -> parameters.append(key, value) }
        }.buildString()
    }

    fun encryptPayload(payload: Map<String, Any>): String =
        encryptText(payload.toJsonElement().toString())

    /** Encrypts arbitrary text with the same key/IV the H5 page uses for payloads and run files. */
    fun encryptText(plaintext: String): String =
        Base64.encode(casAesCbc128(AES_KEY, AES_IV, plaintext.encodeToByteArray(), decrypt = false))

    fun decryptPayload(value: String?): JsonElement? {
        if (value.isNullOrBlank()) return null
        return try {
            val encrypted = Base64.decode(value.filterNot(Char::isWhitespace))
            val json = casAesCbc128(AES_KEY, AES_IV, encrypted, decrypt = true).decodeToString()
            AppJson.parseToJsonElement(json)
        } catch (_: Exception) {
            null
        }
    }

    fun userInfoRequest(launch: FitnessLaunch): CasRequest = encryptedRequest("WpLogin/UserInfo",
        buildApiPayload(launch.session, extra = mapOf("uid" to (launch.session["uid"] ?: ""))), launch.referer)

    fun userInfoResponse(code: Int, body: String): JsonObject? {
        checkNotServerError(code)
        if (code !in 200..299 || sportsAuthFailure(body)) return null
        return unwrapUserInfo(body)
    }

    /** 学校体测系统 5xx 时直说是学校的问题：错误页没有回调参数，不拦的话会误报成「回调缺少会话参数」。 */
    fun checkNotServerError(code: Int) {
        if (code >= 500) throw FitnessServiceUnavailableException(code)
    }

    fun unwrapUserInfo(body: String): JsonObject? {
        val data = parseEnvelope(body) ?: return null
        return data.takeIf { it.entries.isNotEmpty() }
    }

    /**
     * 解开 v3 信封：整段密文、`{status:1,data:密文}` 或明文 `{status:1,data:{...}}`。
     * 返回业务 data 对象；学年/成绩接口的 data 就是这个对象。
     */
    fun parseEnvelope(body: String): JsonObject? {
        val trimmed = body.trim()
        val decryptedDirect = decryptPayload(trimmed)
        if (decryptedDirect is JsonObject) return decryptedDirect
        val root = runCatching { trimmed.safeParseJsonObject() }.getOrNull() ?: return null
        if (root.get("status")?.intValue != 1) return null
        val data = root.get("data") ?: return null
        if (data.isNull) return null
        if (data.isObject) return data.jsonObject
        if (data.isPrimitive) {
            val inner = decryptPayload(data.stringValue)
            if (inner is JsonObject) return inner
        }
        return null
    }

    fun encryptedRequest(path: String, payload: Map<String, Any>, referer: String): CasRequest =
        formRequest(path, listOf("ostype" to "5", "data" to encryptPayload(payload)), legacy = false, referer = referer)

    fun formRequest(
        path: String,
        fields: List<Pair<String, String>>,
        legacy: Boolean,
        referer: String = H5_HOME_URL,
    ): CasRequest {
        require(path.matches(Regex("[A-Za-z0-9_]+(?:/[A-Za-z0-9_]+)+")) &&
            casAtSite(referer, TARGET_HOST)) { "校园体育请求地址无效" }
        return CasRequest(
            "${if (legacy) LEGACY_API_ROOT else API_V3}/$path",
            mapOf("Origin" to ORIGIN, "Referer" to referer, "X-Requested-With" to "XMLHttpRequest"),
            form = fields,
        )
    }

    private fun md5Hex(source: String): String = casMd5(source.encodeToByteArray()).toHex()

    private fun parseQuery(raw: String): Map<String, String> {
        if (raw.isBlank()) return emptyMap()
        return raw.split("&").mapNotNull { part ->
            if (part.isBlank()) return@mapNotNull null
            val key = part.substringBefore("=")
            val value = requireNotNull(decodeUrlComponentOrNull(part.substringAfter("=", ""))) {
                "校园体育回调参数格式无效"
            }
            if (key.isBlank()) null else key to value
        }.toMap()
    }
}

private val encodedDot = Regex("%2e", RegexOption.IGNORE_CASE)

/** Keep Ktor and OkHttp aligned when the school provides a relative link. */
internal fun resolveFitnessLink(base: Url, value: String): Url? {
    if (value.isBlank() || value.any { it.isISOControl() || it == '\\' }) return null
    val url = runCatching { URLBuilder(base).takeFrom(value).build() }.getOrNull()
        ?.takeIf { it.protocol == URLProtocol.HTTPS && it.user == null && it.password == null }
        ?: return null
    val segments = mutableListOf<String>()
    for (segment in url.encodedPath.split('/').drop(1)) {
        when (segment.replace(encodedDot, ".")) {
            "." -> Unit
            ".." -> if (segments.isNotEmpty()) segments.removeAt(segments.lastIndex) else Unit
            else -> segments.add(segment)
        }
    }
    return URLBuilder(url).apply { encodedPath = "/" + segments.joinToString("/") }.build()
}
