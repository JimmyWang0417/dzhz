package com.xjtu.toolbox.archive.sync

import com.xjtu.toolbox.archive.ArchiveRegistry
import com.xjtu.toolbox.archive.StoreValue
import com.xjtu.toolbox.util.AppJson
import com.xjtu.toolbox.util.Sha256
import kotlin.io.encoding.Base64
import kotlin.io.encoding.ExperimentalEncodingApi
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

/** 单键值编码、无歧义复合键、设备短标识与媒体 Base64/Blob 转换辅助。 */
internal object SyncValueCodec {
    const val BLOB_MARKER_PREFIX = "dzhz-blob:"
    const val KIND_SETTINGS_MEDIA = "settings_media"
    const val KIND_BINARY_FILE = "binary_file"

    fun entryKey(namespace: String, item: String): String = "${namespace.length}:$namespace/$item"

    /** [entryKey] 的反向；不是这种写法 ⇒ null。 */
    fun splitEntryKey(entryKey: String): Pair<String, String>? {
        val start = entryKey.indexOf(':') + 1
        val slash = start + (entryKey.take(maxOf(start - 1, 0)).toIntOrNull() ?: return null)
        if (entryKey.getOrNull(slash) != '/') return null
        return entryKey.substring(start, slash) to entryKey.substring(slash + 1)
    }

    fun fileKey(suffix: String, relPath: String): String = entryKey(suffix, relPath)

    fun blobRefKey(kind: String, key: String): String = "$kind:$key"

    fun isForbiddenStore(base: String, rawName: String): Boolean =
        ArchiveRegistry.isExcluded(base) ||
            ArchiveRegistry.isExcluded(rawName) ||
            ArchiveRegistry.isCredential(base) ||
            ArchiveRegistry.isCredential(rawName)

    fun sanitizeDeviceShort(deviceId: String): String {
        val cleaned = deviceId.lowercase().filter { it in 'a'..'z' || it in '0'..'9' }
        return cleaned.take(8).ifEmpty { "device" }
    }

    fun isBlobMarker(raw: String): Boolean = raw.startsWith(BLOB_MARKER_PREFIX)

    fun blobShaOfMarker(raw: String): String? =
        raw.takeIf(::isBlobMarker)?.removePrefix(BLOB_MARKER_PREFIX)?.takeIf { it.isNotBlank() }

    fun toBlobMarker(sha256: String): String = "$BLOB_MARKER_PREFIX$sha256"

    fun encodeValueJson(value: StoreValue, at: Long? = null): String {
        val v: JsonElement = when (value) {
            is StoreValue.S -> JsonPrimitive(value.v)
            is StoreValue.B -> JsonPrimitive(value.v)
            is StoreValue.I -> JsonPrimitive(value.v)
            is StoreValue.L -> JsonPrimitive(value.v)
            is StoreValue.F -> JsonPrimitive(value.v)
            is StoreValue.SetValue -> JsonArray(value.v.distinct().sorted().map(::JsonPrimitive))
        }
        val fields = linkedMapOf<String, JsonElement>(
            "t" to JsonPrimitive(value.tag),
            "v" to v,
        )
        if (at != null) fields["at"] = JsonPrimitive(at)
        return JsonObject(fields).toString()
    }

    fun decodeValueJson(raw: String): Pair<StoreValue, Long?>? = runCatching {
        val obj = AppJson.parseToJsonElement(raw) as? JsonObject ?: return null
        val tag = (obj["t"] as? JsonPrimitive)?.content ?: return null
        val v = obj["v"] ?: return null
        val at = (obj["at"] as? JsonPrimitive)?.content?.toLongOrNull()
        val value: StoreValue = when (tag) {
            "s" -> StoreValue.S((v as? JsonPrimitive)?.content ?: "")
            "b" -> StoreValue.B((v as? JsonPrimitive)?.content?.toBoolean() ?: false)
            "i" -> StoreValue.I((v as? JsonPrimitive)?.content?.toIntOrNull() ?: 0)
            "l" -> StoreValue.L((v as? JsonPrimitive)?.content?.toLongOrNull() ?: 0L)
            "f" -> StoreValue.F((v as? JsonPrimitive)?.content?.toFloatOrNull() ?: 0f)
            "set" -> StoreValue.SetValue(
                (v as? JsonArray)?.mapNotNull { (it as? JsonPrimitive)?.content }.orEmpty()
            )
            else -> return null
        }
        value to at
    }.getOrNull()

    fun hashValue(value: StoreValue): String = Sha256.hex(encodeValueJson(value, at = null))

    fun hashString(text: String): String = Sha256.hex(text)

    fun canonicalJson(element: JsonElement): String = when (element) {
        is JsonObject -> element.entries.sortedBy { it.key }.joinToString(
            prefix = "{",
            postfix = "}",
            separator = ",",
        ) { (k, v) -> "${JsonPrimitive(k)}:${canonicalJson(v)}" }
        is JsonArray -> element.joinToString(prefix = "[", postfix = "]", separator = ",") { canonicalJson(it) }
        else -> element.toString()
    }

    @OptIn(ExperimentalEncodingApi::class)
    fun decodeMediaBase64(raw: String): Pair<ByteArray, String>? {
        val trimmed = raw.trim()
        if (trimmed.isEmpty() || isBlobMarker(trimmed)) return null
        if (isPathOrUrl(trimmed)) return null
        val (dataMime, payload) = splitDataUrl(trimmed)
        val compact = payload.filterNot { it == ' ' || it == '\n' || it == '\r' || it == '\t' }
        if (compact.length < 4) return null
        val bytes = runCatching { Base64.Default.decode(compact) }.getOrNull() ?: return null
        if (bytes.isEmpty()) return null
        return bytes to sniffMime(bytes, dataMime)
    }

    @OptIn(ExperimentalEncodingApi::class)
    fun encodeBase64(bytes: ByteArray): String = Base64.Default.encode(bytes)

    @OptIn(ExperimentalEncodingApi::class)
    fun decodeBase64(raw: String): ByteArray? = runCatching { Base64.Default.decode(raw) }.getOrNull()

    fun sniffMime(bytes: ByteArray, fallback: String? = null): String = when {
        bytes.size >= 12 &&
            bytes[0] == 'R'.code.toByte() && bytes[1] == 'I'.code.toByte() &&
            bytes[2] == 'F'.code.toByte() && bytes[3] == 'F'.code.toByte() &&
            bytes[8] == 'W'.code.toByte() && bytes[9] == 'E'.code.toByte() &&
            bytes[10] == 'B'.code.toByte() && bytes[11] == 'P'.code.toByte() -> "image/webp"
        bytes.size >= 3 &&
            bytes[0] == 0xFF.toByte() && bytes[1] == 0xD8.toByte() && bytes[2] == 0xFF.toByte() -> "image/jpeg"
        bytes.size >= 4 &&
            bytes[0] == 0x89.toByte() && bytes[1] == 'P'.code.toByte() &&
            bytes[2] == 'N'.code.toByte() && bytes[3] == 'G'.code.toByte() -> "image/png"
        bytes.size >= 4 &&
            bytes[0] == 'G'.code.toByte() && bytes[1] == 'I'.code.toByte() && bytes[2] == 'F'.code.toByte() -> "image/gif"
        !fallback.isNullOrBlank() -> fallback
        else -> "application/octet-stream"
    }

    fun mimeForPath(relPath: String): String {
        val lower = relPath.lowercase()
        return when {
            lower.endsWith(".jpg") || lower.endsWith(".jpeg") -> "image/jpeg"
            lower.endsWith(".png") -> "image/png"
            lower.endsWith(".webp") -> "image/webp"
            lower.endsWith(".gif") -> "image/gif"
            lower.endsWith(".ttf") -> "font/ttf"
            lower.endsWith(".otf") -> "font/otf"
            lower.endsWith(".woff2") -> "font/woff2"
            else -> "application/octet-stream"
        }
    }

    private fun isPathOrUrl(s: String): Boolean =
        s.startsWith("/") || s.startsWith("content://") || s.startsWith("file://") ||
            s.startsWith("http://") || s.startsWith("https://")

    private fun splitDataUrl(trimmed: String): Pair<String?, String> {
        if (!trimmed.startsWith("data:")) return null to trimmed
        val comma = trimmed.indexOf(',')
        if (comma <= 5) return null to trimmed
        val header = trimmed.substring(5, comma)
        if (!header.endsWith(";base64")) return null to trimmed
        val mime = header.removeSuffix(";base64").ifBlank { null }
        return mime to trimmed.substring(comma + 1)
    }
}
