package com.xjtu.toolbox.agent

import com.xjtu.toolbox.util.AppJson
import com.xjtu.toolbox.util.obj
import com.xjtu.toolbox.util.safeStringOrNull
import com.xjtu.toolbox.util.stringValue
import kotlinx.serialization.json.jsonObject

/** DeepSeek 语音识别（`/v1/tools/asr`）的接口约定：整段 16-bit PCM WAV 进、整段文字出，不支持流式。 */
object DeepSeekSpeech {
    const val PATH = "/v1/tools/asr"
    const val FIELD = "file"
    const val FILENAME = "speech.wav"
    const val CONTENT_TYPE = "audio/wav"

    fun transcript(status: Int, response: String): String {
        val json = runCatching { AppJson.parseToJsonElement(response.trim()).jsonObject }.getOrNull()
        val message = json?.obj("error")?.get("message")?.stringValue
        if (status !in 200..299) error(when (status) {
            401 -> "DeepSeek Key 无效"
            402 -> "DeepSeek 账户余额不足"
            413 -> "录音太长"
            429 -> "请求太频繁，稍后再试"
            else -> message?.takeIf { it.isNotBlank() } ?: "识别失败（HTTP $status）"
        })
        return json?.get("text").safeStringOrNull()?.trim() ?: error(message ?: "识别结果解析失败")
    }
}
