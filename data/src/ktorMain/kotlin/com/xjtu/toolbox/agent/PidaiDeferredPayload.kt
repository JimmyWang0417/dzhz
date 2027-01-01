package com.xjtu.toolbox.agent

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/** 小岱延迟通知的载荷编码（与鸿蒙端后台任务契约对齐）。 */
object PidaiDeferredPayload {
    const val WORK_ID = 20
    const val NOTICE_ID = 3500
    const val MAX_BYTES = 60_000
    const val MAX_NOTICES = 5

    data class Notice(val id: Int, val title: String, val detail: String, val clickUri: String)

    fun clip(text: String, maxUnits: Int): String {
        if (text.length <= maxUnits) return text
        if (maxUnits <= 1) return "…"
        val end = if (text[maxUnits - 2].isHighSurrogate()) maxUnits - 2 else maxUnits - 1
        return text.take(end) + "…"
    }

    fun encode(notices: List<Notice>, maxBytes: Int = MAX_BYTES): String {
        if (notices.isEmpty()) return ""
        val bounded = notices.take(MAX_NOTICES)
        var titleLimit = 96
        var detailLimit = 384
        repeat(8) {
            val json = buildJsonObject {
                put("notices", JsonArray(bounded.map { n ->
                    val detail = clip(n.detail, detailLimit)
                    buildJsonObject {
                        put("id", n.id)
                        put("body", buildJsonObject {
                            put("title", clip(n.title, titleLimit))
                            put("detail", detail)
                            put("expandedText", detail)
                            put("clickUri", n.clickUri)
                        })
                    }
                }))
            }.toString()
            if (json.encodeToByteArray().size <= maxBytes) return json
            titleLimit = (titleLimit / 2).coerceAtLeast(16)
            detailLimit = (detailLimit / 2).coerceAtLeast(24)
        }
        return ""
    }
}
