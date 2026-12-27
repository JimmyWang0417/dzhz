package com.xjtu.toolbox.agent

import com.xjtu.toolbox.network.l10n.NetworkStrings
import io.ktor.client.HttpClient
import io.ktor.client.network.sockets.ConnectTimeoutException
import io.ktor.client.network.sockets.SocketTimeoutException
import io.ktor.client.plugins.HttpRequestTimeoutException
import io.ktor.client.plugins.timeout
import io.ktor.client.request.bearerAuth
import io.ktor.client.request.forms.MultiPartFormDataContent
import io.ktor.client.request.forms.formData
import io.ktor.client.request.preparePost
import io.ktor.client.request.setBody
import io.ktor.client.statement.bodyAsChannel
import io.ktor.http.Headers
import io.ktor.http.HttpHeaders
import io.ktor.utils.io.readRemaining
import kotlinx.coroutines.CancellationException
import kotlinx.io.readByteArray

/** 语音转文字，失败给一句能直接提示用户的原因。传进来的客户端不要跟重定向、不要自动重试。 */
suspend fun HttpClient.requestSpeechTranscript(apiKey: String, wav: ByteArray): Result<String> =
    try {
        if (apiKey.isBlank() || apiKey.any(Char::isISOControl)) error(NetworkStrings.current.speechCheckApiKey)
        val text = preparePost(AgentConfig.DEEPSEEK_BASE_URL + DeepSeekSpeech.PATH) {
            bearerAuth(apiKey)
            timeout {
                connectTimeoutMillis = 10_000
                socketTimeoutMillis = 60_000
                requestTimeoutMillis = 90_000
            }
            setBody(MultiPartFormDataContent(formData {
                append(DeepSeekSpeech.FIELD, wav, Headers.build {
                    append(HttpHeaders.ContentType, DeepSeekSpeech.CONTENT_TYPE)
                    append(HttpHeaders.ContentDisposition, "filename=\"${DeepSeekSpeech.FILENAME}\"")
                })
            }))
        }.execute { response ->
            val limit = 1_048_576
            val data = response.bodyAsChannel().readRemaining(limit.toLong() + 1).readByteArray()
            if (data.size > limit) error(NetworkStrings.current.speechResultTooLong)
            DeepSeekSpeech.transcript(response.status.value, data.decodeToString())
        }
        Result.success(text)
    } catch (cancelled: CancellationException) {
        throw cancelled
    } catch (_: HttpRequestTimeoutException) {
        Result.failure(IllegalStateException(NetworkStrings.current.speechTimeout))
    } catch (_: ConnectTimeoutException) {
        Result.failure(IllegalStateException(NetworkStrings.current.speechTimeout))
    } catch (_: SocketTimeoutException) {
        Result.failure(IllegalStateException(NetworkStrings.current.speechTimeout))
    } catch (failure: Exception) {
        val message = (failure as? IllegalStateException)?.message
        Result.failure(IllegalStateException(message ?: NetworkStrings.current.speechNetworkFailed))
    }
