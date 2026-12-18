package com.xjtu.toolbox.agent

import com.xjtu.toolbox.network.HttpClients
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.MultipartBody
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody

/**
 * DeepSeek 语音识别（`/v1/tools/asr`）：整段 16-bit PCM WAV 进、整段文字出，不支持流式。
 * 单段最长 120 秒、不超过 8 MiB；立体声只认左声道。
 */
class DeepSeekAsr(
    private val apiKey: String,
    private val baseUrl: String = AgentConfig.DEEPSEEK_BASE_URL,
) {
    /** 成功给文字，失败给一句能直接提示用户的原因。 */
    suspend fun transcribe(wav: ByteArray): Result<String> = withContext(Dispatchers.IO) {
        if (apiKey.isBlank()) return@withContext Result.failure(IllegalStateException("没有配置 DeepSeek Key"))
        val body = MultipartBody.Builder().setType(MultipartBody.FORM)
            .addFormDataPart(DeepSeekSpeech.FIELD, DeepSeekSpeech.FILENAME, wav.toRequestBody(WAV))
            .build()
        runCatching {
            client.newCall(
                Request.Builder().url(baseUrl + DeepSeekSpeech.PATH).header("Authorization", "Bearer $apiKey").post(body).build()
            ).execute().use { resp ->
                DeepSeekSpeech.transcript(resp.code, resp.body.string())
            }
        }.recoverCatching { e ->
            throw if (e is java.io.IOException) IllegalStateException(if (e is java.io.InterruptedIOException) "识别超时" else "网络不通，识别失败") else e
        }
    }

    companion object {
        const val SAMPLE_RATE = SpeechPcm.SAMPLE_RATE
        /** 服务端上限 120 秒，留点余量。 */
        const val MAX_SECONDS = SpeechPcm.MAX_SECONDS

        private val WAV = DeepSeekSpeech.CONTENT_TYPE.toMediaType()

        /** 单声道 16-bit PCM 套上 44 字节的 WAV 头。 */
        fun wav(pcm: ByteArray, sampleRate: Int = SAMPLE_RATE): ByteArray = SpeechPcm.wav(pcm, sampleRate)

        private val client by lazy {
            HttpClients.base.newBuilder()
                .connectTimeout(10, TimeUnit.SECONDS)
                .readTimeout(60, TimeUnit.SECONDS)
                .callTimeout(90, TimeUnit.SECONDS)
                .build()
        }
    }
}
