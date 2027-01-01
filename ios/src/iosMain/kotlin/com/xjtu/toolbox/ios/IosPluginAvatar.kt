package com.xjtu.toolbox.ios

import androidx.compose.ui.graphics.ImageBitmap
import com.xjtu.toolbox.platform.synchronizedBlock
import io.github.dzhz.ui.platform.decodeImageFull
import io.github.dzhz.ui.platform.decodeImageSize

private const val MAX_AVATAR_BYTES = 2L * 1024 * 1024
private const val MAX_AVATAR_EDGE = 1_024
private const val MAX_AVATAR_PIXELS = 512L * 512
private const val MAX_AVATAR_CACHE_ENTRIES = 64

internal fun decodeIosPluginAvatar(bytes: ByteArray): ImageBitmap? {
    if (bytes.isEmpty() || bytes.size > MAX_AVATAR_BYTES) return null
    // A small compressed file can still expand to a very large bitmap.
    val size = decodeImageSize(bytes) ?: return null
    if (size.width !in 1..MAX_AVATAR_EDGE || size.height !in 1..MAX_AVATAR_EDGE ||
        size.width.toLong() * size.height > MAX_AVATAR_PIXELS
    ) return null
    return decodeImageFull(bytes)
}

internal class IosPluginAvatarCache {
    private class Entry(val image: ImageBitmap?)

    private val entries = linkedMapOf<String, Entry>()
    private var revision = 0L

    fun getOrLoad(key: String, read: (limit: Long) -> ByteArray?): ImageBitmap? {
        val (hit, startedAt) = synchronizedBlock(entries) {
            val cached = entries.remove(key)
            if (cached != null) entries[key] = cached
            cached to revision
        }
        if (hit != null) return hit.image
        // iOS shares the lock across stores. Read and decode outside it.
        val image = runCatching { read(MAX_AVATAR_BYTES)?.let(::decodeIosPluginAvatar) }.getOrNull()
        synchronizedBlock(entries) {
            if (revision == startedAt) {
                entries[key] = Entry(image)
                if (entries.size > MAX_AVATAR_CACHE_ENTRIES) entries.remove(entries.keys.first())
            }
        }
        return image
    }

    fun invalidate(pluginId: String) {
        synchronizedBlock(entries) {
            revision++
            entries.keys.removeAll { it.startsWith("$pluginId:") }
        }
    }
}
