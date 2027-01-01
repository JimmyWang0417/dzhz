package com.xjtu.toolbox.harmony

import com.xjtu.toolbox.agent.AgentAlarmPlan
import com.xjtu.toolbox.agent.AgentVision
import com.xjtu.toolbox.agent.ToolReply
import com.xjtu.toolbox.agent.agentAlarmPlan
import com.xjtu.toolbox.nav.SharedMaterialText
import com.xjtu.toolbox.util.AppJson
import kotlinx.coroutines.CancellationException
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.put
import kotlin.io.encoding.Base64

private const val MAX_PLATFORM_IMAGE_BYTES = 2 * 1024 * 1024
private const val MAX_PLATFORM_IMAGE_BASE64_CHARS = ((MAX_PLATFORM_IMAGE_BYTES + 2) / 3) * 4
private const val MAX_SHARED_PAYLOAD_CHARS = 12 * 1024 * 1024

private fun isJpeg(bytes: ByteArray): Boolean =
    bytes.size in 3..MAX_PLATFORM_IMAGE_BYTES && bytes[0] == 0xff.toByte() && bytes[1] == 0xd8.toByte()

internal fun decodeJpegBase64(raw: String): ByteArray? {
    if (raw.isEmpty() || raw.length > MAX_PLATFORM_IMAGE_BASE64_CHARS || raw.any { it.isWhitespace() }) return null
    val bytes = runCatching { Base64.decode(raw) }.getOrNull() ?: return null
    return bytes.takeIf(::isJpeg)
}

internal suspend fun agentSetAlarm(hour: Int?, minute: Int?, message: String?, days: String?): String =
    when (val plan = agentAlarmPlan(hour, minute, days)) {
        is AgentAlarmPlan.Invalid -> plan.reply
        is AgentAlarmPlan.Ok -> {
            val label = message?.trim()?.takeIf { it.isNotEmpty() }?.take(120)
            val body = buildJsonObject {
                put("hour", plan.hour)
                put("minute", plan.minute)
                if (label != null) put("message", label)
                if (plan.repeatOnIsoDays.isNotEmpty()) {
                    put("days", buildJsonArray {
                        plan.repeatOnIsoDays.sorted().forEach { add(kotlinx.serialization.json.JsonPrimitive(it)) }
                    })
                }
            }.toString()
            val reply = try {
                Host.call("agentSetAlarm", "", body)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (e: Exception) {
                return ToolReply.failed("set_alarm", e.message ?: "unavailable")
            }
            val obj = runCatching { AppJson.parseToJsonElement(reply).jsonObject }.getOrNull()
                ?: return ToolReply.failed("set_alarm", "invalid_response")
            if ((obj["ok"] as? JsonPrimitive)?.booleanOrNull == true) {
                val time = "${plan.hour.toString().padStart(2, '0')}:${plan.minute.toString().padStart(2, '0')}"
                val id = (obj["id"] as? JsonPrimitive)?.intOrNull
                buildString {
                    append("ok: alarm_set; time: ")
                    append(time)
                    if (label != null) append("; label: ").append(label)
                    if (id != null) append("; id: ").append(id)
                }
            } else {
                val reason = (obj["reason"] as? JsonPrimitive)?.takeIf { it.isString }?.content
                    ?: "publish_failed"
                ToolReply.failed("set_alarm", reason)
            }
        }
    }

internal fun agentKeepAlive(active: Boolean) {
    Host.post("agentKeepAlive", if (active) "1" else "0")
}

internal suspend fun agentPageSnapshot(privacyBlocked: Boolean = false): String? {
    if (privacyBlocked) return null
    val raw = try {
        Host.call("agentSnapshot", "")
    } catch (cancelled: CancellationException) {
        throw cancelled
    } catch (_: Exception) {
        return null
    }
    if (decodeJpegBase64(raw) == null) return null
    return "data:image/jpeg;base64,$raw"
}

internal data class DecodedSharedPayload(val text: String, val images: List<ByteArray>)

internal fun decodeSharedPayload(value: String): DecodedSharedPayload? {
    val trimmed = value.trimStart()
    if (!trimmed.startsWith('{')) {
        val text = SharedMaterialText.fromRecordsJson(value) ?: return null
        return DecodedSharedPayload(text, emptyList())
    }
    if (value.length > MAX_SHARED_PAYLOAD_CHARS) return null
    val obj = runCatching { AppJson.parseToJsonElement(value).jsonObject }.getOrNull() ?: return null
    if ((obj["v"] as? JsonPrimitive)?.intOrNull != 2) return null
    val textsElement = obj["texts"]
    val text = when (textsElement) {
        null -> ""
        is JsonArray -> {
            if (textsElement.any { it !is JsonPrimitive || !it.isString || '\u0000' in it.content }) return null
            if (textsElement.isEmpty()) "" else SharedMaterialText.fromRecordsJson(textsElement.toString()).orEmpty()
        }
        else -> return null
    }
    val imagesElement = obj["images"] as? JsonArray ?: return null
    val images = imagesElement.take(AgentVision.MAX_IMAGES_PER_MESSAGE).mapNotNull { entry ->
        val encoded = (entry as? JsonPrimitive)?.takeIf { it.isString }?.content ?: return@mapNotNull null
        decodeJpegBase64(encoded)
    }
    if (text.isBlank() && images.isEmpty()) return null
    return DecodedSharedPayload(text, images)
}
