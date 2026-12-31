package com.xjtu.toolbox.feedback

import com.xjtu.toolbox.util.AppJson
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.decodeFromJsonElement

/**
 * 开发者对一条工单的回复。[by]：回复人（GitHub 用户名），旧回复没有这项时为空。
 *
 * 回复过多次时 [text] 是拼在一起的全部内容，最新的在前，[time]、[by] 属于最新那条；逐条的在 [history]。
 */
data class FeedbackReply(val text: String, val time: String, val by: String = "", val history: List<FeedbackReplyItem> = emptyList()) {
    /** 要显示的每一条，先回的在前。 */
    val items: List<FeedbackReplyItem> get() = history.ifEmpty { listOf(FeedbackReplyItem(text, time, by)) }
}

/** 一次回复。 */
@Serializable
data class FeedbackReplyItem(val text: String = "", val time: String = "", val by: String = "")

/** 接口和本地缓存里的 `history`；只回复过一次的没有这一项。 */
fun feedbackHistoryOf(json: JsonElement?): List<FeedbackReplyItem> =
    json?.let { AppJson.decodeFromJsonElement<List<FeedbackReplyItem>>(it) }.orEmpty()

/** 所有人都能看的问答（开发者勾选「公开」的那批，见 `FeedbackApi.publicQa`）。[by] 同 [FeedbackReply.by]。 */
data class FeedbackPublicQa(
    val question: String,
    val answer: String,
    val category: String = "",
    val by: String = "",
)
