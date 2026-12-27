package com.xjtu.toolbox.core.net

import com.xjtu.toolbox.network.l10n.NetworkStrings
import com.xjtu.toolbox.util.AppJson
import com.xjtu.toolbox.util.safeString
import io.ktor.client.HttpClient
import io.ktor.client.request.get
import io.ktor.client.request.request
import io.ktor.client.request.setBody
import io.ktor.http.ContentType
import io.ktor.http.contentType
import io.ktor.http.HttpMethod
import io.ktor.client.request.parameter
import io.ktor.client.statement.bodyAsText
import kotlinx.serialization.json.JsonObject

/** 这一份 `Campus*Api` 在对谁说话 —— 两种后端共用同一份屏/端口，只是 JSON 形状不同。 */
enum class ApiMode {
    /** 旧形状（默认）：同源反代的 campus-api。 */
    CAMPUS_API,

    /** 新契约：serve 模式的 `:server`（`docs/api-contract.md`）。 */
    SERVE,
}

/**
 * serve 契约的一次取数：成功即 `code == 0`，失败时 `message` 是给用户看的中文短句。
 *
 * 公开（不再是 `internal`）：`*Api` 家族不只在 `:shared:network` 里 —— 例如下载那一族
 * （`/api/downloads`）的模型在 `:feature:lms`，它那一份 API 就住在那里。
 */
suspend fun HttpClient.serveData(
    what: String,
    baseUrl: String,
    path: String,
    query: List<Pair<String, String>> = emptyList(),
): JsonObject {
    val response = get("$baseUrl$path") {
        query.forEach { (k, v) -> if (v.isNotEmpty()) parameter(k, v) }
    }
    val text = response.bodyAsText()
    val envelope = AppJson.parseToJsonElement(text) as? JsonObject
        ?: error(NetworkStrings.current.apiModeNotJsonWithAction(what, response.status.value))
    // `code` 是 JSON 数字；`safeString` 走 JsonPrimitive.content，数字读成 "0" 那一串字符
    val code = envelope["code"].safeString().trim().toIntOrNull()
    if (code != 0) {
        val message = envelope["message"].safeString().trim()
        error("$what：${message.ifBlank { NetworkStrings.current.apiModeHttpStatus(response.status.value) }}")
    }
    return envelope["data"] as? JsonObject
        ?: error(NetworkStrings.current.apiModeMissingDataWithAction(what, response.status.value))
}

/** 「这条取数链只在 serve 契约里」的固定说法。 */
fun serveOnly(what: String, endpoints: String): Nothing = throw UnsupportedOperationException(
    "Endpoint for $what is only available in serve mode ($endpoints, see docs/api-contract.md)",
)


/** serve 契约的一次写（`POST`，例如 `POST /api/library/action`、`POST /api/venue/book`）。 */
suspend fun HttpClient.serveAction(
    baseUrl: String,
    path: String,
    body: String,
    query: List<Pair<String, String>> = emptyList(),
): ServeActionOutcome = serveWrite(baseUrl, path, HttpMethod.Post, body, query)

/**
 * serve 契约的一次写：`POST` / `DELETE`（[method]）。
 *
 * 与 [serveAction] 同一套语义（**业务拒绝 `code != 0` 也是结果，不是异常**），
 * 只是多了两个东西：请求方法与查询参数 —— 下载那一族的三个动词（`…/{id}/pause` 等）与删除
 * 都是没有请求体的 `POST` / `DELETE`，且删除要带 `?deleteFile=`。
 */
suspend fun HttpClient.serveWrite(
    baseUrl: String,
    path: String,
    method: HttpMethod,
    body: String? = null,
    query: List<Pair<String, String>> = emptyList(),
): ServeActionOutcome {
    val response = request("$baseUrl$path") {
        this.method = method
        query.forEach { (k, v) -> if (v.isNotEmpty()) parameter(k, v) }
        if (body != null) {
            contentType(ContentType.Application.Json)
            setBody(body)
        }
    }
    val text = response.bodyAsText()
    val envelope = AppJson.parseToJsonElement(text) as? JsonObject
        ?: error(NetworkStrings.current.apiModeNotJson(response.status.value))
    val code = envelope["code"].safeString().trim().toIntOrNull()
    if (code != 0) {
        val message = envelope["message"].safeString().trim()
            .ifBlank { NetworkStrings.current.apiModeHttpStatus(response.status.value) }
        return ServeActionOutcome(ok = false, message = message, data = null, code = code ?: 0)
    }
    val data = envelope["data"] as? JsonObject
        ?: error(NetworkStrings.current.apiModeMissingData(response.status.value))
    return ServeActionOutcome(ok = true, message = data["message"].safeString(), data = data)
}

/** 一次写动作的结果（见 [serveAction] / [serveWrite]）：业务拒绝（`code != 0`）也是结果，不是异常。 */
data class ServeActionOutcome(
    val ok: Boolean,
    val message: String,
    val data: JsonObject?,
    /** 信封里的 `code`（= HTTP 状态码）：成功 `0`，失败是那一次的状态码。 */
    val code: Int = 0,
)
