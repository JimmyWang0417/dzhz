package com.xjtu.toolbox.harmony

import kotlin.io.encoding.Base64
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/** Opens the system picker with the count from the calling feature. */
internal suspend fun pickSystemPhotos(maxCount: Int, previewMaxEdge: Int? = null, jpegQuality: Int? = null): List<ByteArray> {
    val preparation = previewMaxEdge?.let { edge ->
        buildJsonObject {
            put("maxEdge", edge)
            jpegQuality?.let { put("jpegQuality", it) }
        }.toString()
    }
    val result = Host.call("pickImages", maxCount.toString(), preparation)
    if (result.isEmpty()) return emptyList()
    return withContext(Dispatchers.Default) {
        try {
            val encoded = Json.decodeFromString<List<String>>(result)
            require(encoded.size <= maxCount)
            encoded.map { photo ->
                ensureActive()
                Base64.decode(photo)
            }
        } catch (failure: IllegalArgumentException) {
            throw HostError("图片格式错误")
        }
    }
}
