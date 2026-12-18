@file:OptIn(kotlin.experimental.ExperimentalNativeApi::class, kotlinx.cinterop.ExperimentalForeignApi::class)

package com.xjtu.toolbox.harmony

import com.xjtu.toolbox.util.todayOnCampus
import kotlinx.cinterop.*
import kotlinx.serialization.json.*
import platform.posix.memcpy

/** Form extensions may start cold. Read only the public watch snapshot, without creating a controller. */
@CName("DzhzNoticeForm")
fun noticeForm(directory: CPointer<ByteVar>?, out: CPointer<ByteVar>?, capacity: Int): Int {
    if (directory == null || out == null || capacity <= 0) return 0
    return try {
        val path = directory.toKString()
        if (!path.startsWith('/')) return 0
        Host.directory = path
        val card = NoticeWatchBinding.state.card()
        val today = todayOnCampus()
        val bytes = buildJsonObject {
            put("updated", card.timeText)
            put("emptyTitle", card.emptyTitle)
            put("emptyDetail", card.emptyDetail)
            putJsonArray("rows") {
                card.entries.forEachIndexed { index, entry ->
                    addJsonObject {
                        put("title", entry.title)
                        put("date", entry.dayLabel(today))
                        put("ref", card.reference(index))
                    }
                }
            }
        }.toString().encodeToByteArray()
        if (bytes.size > capacity) return 0
        bytes.usePinned { memcpy(out, it.addressOf(0), bytes.size.convert()) }
        bytes.size
    } catch (_: Throwable) {
        0
    }
}
