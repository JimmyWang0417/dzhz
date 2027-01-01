@file:OptIn(kotlinx.cinterop.ExperimentalForeignApi::class)

package com.xjtu.toolbox.harmony

import com.xjtu.toolbox.auth.casSha256
import com.xjtu.toolbox.harmony.charset.decode_textbook_gb18030
import com.xjtu.toolbox.jiaocai1.Jiaocai1PageDisk
import kotlinx.cinterop.*
import kotlinx.io.IOException
import kotlinx.io.files.Path

internal const val ONLINE_PAGES = "online"
internal fun textbookPartition(accountId: String) = casSha256(accountId.encodeToByteArray()).toHexString()

internal fun textbookDisk(accountId: String): Jiaocai1PageDisk {
    val partition = textbookPartition(accountId)
    return Jiaocai1PageDisk({ Path(textbookPageCacheDirectory(), ONLINE_PAGES, partition) }) { path ->
        lastModifiedMillis(path.toString()) / 1000L
    }
}

/** The textbook server sends GB18030 on direct connections and UTF-8 through WebVPN. */
internal fun decodeCampusGbkBytes(bytes: ByteArray): String {
    if (bytes.isEmpty()) return ""
    if (bytes.size > Int.MAX_VALUE / 3) throw IOException("无法解码校方响应")
    val output = ByteArray(bytes.size * 3)
    val length = bytes.usePinned { input ->
        output.usePinned { destination ->
            decode_textbook_gb18030(input.addressOf(0), bytes.size.toULong(),
                destination.addressOf(0), output.size.toULong())
        }
    }
    if (length < 0 || length > output.size) throw IOException("无法解码校方响应")
    return output.decodeToString(endIndex = length.toInt())
}

internal fun decodeCampusText(bytes: ByteArray): String {
    val utf8 = bytes.decodeToString()
    return if ('\uFFFD' in utf8) decodeCampusGbkBytes(bytes) else utf8
}
