package com.xjtu.toolbox.ios

import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import com.xjtu.toolbox.agent.AgentVoiceInput
import com.xjtu.toolbox.agent.MobileAgentVoice
import com.xjtu.toolbox.agent.SpeechCapture
import com.xjtu.toolbox.agent.SpeechPcm
import com.xjtu.toolbox.agent.SpeechPermission
import com.xjtu.toolbox.campus.iosSpeechTranscript
import com.xjtu.toolbox.platform.showBriefMessage
import com.xjtu.toolbox.platform.synchronizedBlock
import kotlinx.cinterop.get
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.IO
import kotlinx.coroutines.selects.select
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import platform.AVFAudio.AVAudioEngine
import platform.AVFAudio.AVAudioPCMBuffer
import platform.AVFAudio.AVAudioSession
import platform.AVFAudio.AVAudioSessionCategoryRecord
import platform.AVFAudio.AVAudioSessionRecordPermissionGranted
import platform.AVFAudio.AVAudioSessionRecordPermissionUndetermined
import platform.AVFAudio.AVAudioSessionSetActiveOptionNotifyOthersOnDeactivation
import platform.AVFAudio.setActive
import platform.Foundation.NSFileManager
import platform.Foundation.NSLocale
import platform.Foundation.NSTemporaryDirectory
import platform.Foundation.NSURL
import platform.Foundation.writeToFile
import platform.Speech.SFSpeechRecognizer
import platform.Speech.SFSpeechRecognizerAuthorizationStatus
import platform.Speech.SFSpeechURLRecognitionRequest
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException
import kotlin.uuid.ExperimentalUuidApi
import kotlin.uuid.Uuid
import com.xjtu.toolbox.ios.l10n.IosStrings

/** 小岱的语音输入：优先用系统的中文识别，系统的用不了时才交给用户配的 DeepSeek。 */
@Composable
internal fun rememberIosAgentVoice(host: IosAgentHost): AgentVoiceInput {
    val scope = rememberCoroutineScope()
    val voice = remember(host, scope) {
        MobileAgentVoice(
            scope = scope,
            permission = ::requestIosSpeech,
            capture = IosMicrophone,
            recognize = ::iosSpeechTranscript,
            available = host.captureSession(),
            notify = ::showBriefMessage,
            offlineRecognizer = { if (iosRecognizer() != null) ::recognizeOnIos else null },
        )
    }
    DisposableEffect(voice) { onDispose { voice.discard() } }
    return voice
}

/** 麦克风必须给；语音识别没给也能用，只是识别改走 DeepSeek。 */
private suspend fun requestIosSpeech(): SpeechPermission = withContext(Dispatchers.Main) {
    val audio = AVAudioSession.sharedInstance()
    var asked = false
    if (audio.recordPermission() == AVAudioSessionRecordPermissionUndetermined) {
        asked = true
        suspendCancellableCoroutine<Unit> { waiting ->
            audio.requestRecordPermission { if (waiting.isActive) waiting.resume(Unit) }
        }
    }
    if (audio.recordPermission() != AVAudioSessionRecordPermissionGranted) return@withContext SpeechPermission.DENIED
    val undecided = SFSpeechRecognizerAuthorizationStatus.SFSpeechRecognizerAuthorizationStatusNotDetermined
    if (SFSpeechRecognizer.authorizationStatus() == undecided) {
        asked = true
        suspendCancellableCoroutine<Unit> { waiting ->
            SFSpeechRecognizer.requestAuthorization { if (waiting.isActive) waiting.resume(Unit) }
        }
    }
    if (asked) SpeechPermission.GRANTED_NOW else SpeechPermission.GRANTED
}

/** 录音交给公共层攒着，这里只负责开关麦克风和换成 16 kHz 单声道。 */
private object IosMicrophone : SpeechCapture {
    override suspend fun record(stop: Deferred<Unit>, receive: (ByteArray, Int) -> Boolean): Boolean = withContext(Dispatchers.IO) {
        if (stop.isCompleted) return@withContext true
        val session = AVAudioSession.sharedInstance()
        if (!session.setCategory(AVAudioSessionCategoryRecord, error = null) || !session.setActive(true, error = null)) {
            return@withContext false
        }
        val engine = AVAudioEngine()
        val input = engine.inputNode
        val lock = Any()
        var open = true
        val full = CompletableDeferred<Unit>()
        var tapped = false
        try {
            val format = input.outputFormatForBus(0uL)
            // 麦克风被通话占着时采样率是 0，这时装采集会让系统直接终止 App
            if (format.sampleRate <= 0.0 || format.channelCount == 0u) return@withContext false
            val resampler = Resampler(format.sampleRate)
            tapped = true
            input.installTapOnBus(0uL, bufferSize = 4096u, format = format) { buffer, _ ->
                val samples = buffer?.let(resampler::convert) ?: return@installTapOnBus
                synchronizedBlock(lock) {
                    if (open && samples.isNotEmpty() && !receive(samples, samples.size)) full.complete(Unit)
                }
                samples.fill(0)
            }
            engine.prepare()
            if (!engine.startAndReturnError(null)) return@withContext false
            select<Unit> {
                stop.onAwait { }
                full.onAwait { }
            }
            true
        } finally {
            // 先关上口子再拆麦克风：返回之后不能再有数据写进公共层的缓冲
            synchronizedBlock(lock) { open = false }
            if (tapped) input.removeTapOnBus(0uL)
            engine.stop()
            session.setActive(false, withOptions = AVAudioSessionSetActiveOptionNotifyOthersOnDeactivation, error = null)
        }
    }
}

/** 按时间取平均降到 16 kHz，输出 16 位小端。跨缓冲的零头留到下一块。 */
private class Resampler(rate: Double) {
    private val step = rate / SpeechPcm.SAMPLE_RATE
    private var consumed = 0.0
    private var sum = 0f
    private var count = 0

    fun convert(buffer: AVAudioPCMBuffer): ByteArray? {
        val channel = buffer.floatChannelData?.get(0) ?: return null
        val frames = buffer.frameLength.toInt()
        val out = ByteArray((frames / step).toInt() * 2 + 64)
        var size = 0
        for (index in 0 until frames) {
            sum += channel[index]
            count++
            consumed += 1.0
            while (consumed >= step && size + 1 < out.size) {
                val value = ((if (count > 0) sum / count else channel[index]) * Short.MAX_VALUE)
                    .coerceIn(Short.MIN_VALUE.toFloat(), Short.MAX_VALUE.toFloat()).toInt()
                out[size++] = value.toByte()
                out[size++] = (value shr 8).toByte()
                consumed -= step
                sum = 0f
                count = 0
            }
        }
        return out.copyOf(size)
    }
}

private fun iosRecognizer(): SFSpeechRecognizer? {
    val allowed = SFSpeechRecognizerAuthorizationStatus.SFSpeechRecognizerAuthorizationStatusAuthorized
    if (SFSpeechRecognizer.authorizationStatus() != allowed) return null
    // 系统不支持这种语言时，构造会抛空指针
    return runCatching { SFSpeechRecognizer(locale = NSLocale(localeIdentifier = "zh-CN")) }.getOrNull()?.takeIf { it.isAvailable() }
}

/** 系统一次最多认一分钟，长录音切成几段依次认。能在本机识别时不联网。 */
private suspend fun recognizeOnIos(wav: ByteArray): Result<String> {
    val recognizer = iosRecognizer() ?: return Result.failure(IllegalStateException(IosStrings.current.speechUnavailable))
    return try {
        val pcm = wav.copyOfRange(WAV_HEADER, wav.size)
        val step = SpeechPcm.segmentBytes(pcm.size, 55)
        val text = StringBuilder()
        for (start in pcm.indices step step) {
            text.append(recognize(recognizer, SpeechPcm.wav(pcm.copyOfRange(start, minOf(start + step, pcm.size)))))
        }
        Result.success(text.toString())
    } catch (cancel: CancellationException) {
        throw cancel
    } catch (e: Exception) {
        Result.failure(IllegalStateException(IosStrings.current.speechFailedRetry, e))
    }
}

private const val WAV_HEADER = 44
private const val NO_SPEECH = 1110L

@OptIn(ExperimentalUuidApi::class)
private suspend fun recognize(recognizer: SFSpeechRecognizer, wav: ByteArray): String {
    val path = NSTemporaryDirectory() + "speech-${Uuid.random()}.wav"
    try {
        check(withContext(Dispatchers.IO) { wav.toNSData().writeToFile(path, atomically = true) }) { IosStrings.current.speechWriteFailed }
        val request = SFSpeechURLRecognitionRequest(uRL = NSURL.fileURLWithPath(path))
        request.shouldReportPartialResults = false
        request.addsPunctuation = true
        if (recognizer.supportsOnDeviceRecognition()) request.requiresOnDeviceRecognition = true
        return withContext(Dispatchers.Main) {
            suspendCancellableCoroutine { waiting ->
                val task = recognizer.recognitionTaskWithRequest(request) { result, error ->
                    if (!waiting.isActive) return@recognitionTaskWithRequest
                    when {
                        result != null && result.isFinal() -> waiting.resume(result.bestTranscription.formattedString)
                        // 没听到人声时系统也报错，当作空结果，由公共层提示「没听清」
                        error != null && error.code == NO_SPEECH -> waiting.resume("")
                        error != null -> waiting.resumeWithException(IllegalStateException(error.localizedDescription))
                    }
                }
                waiting.invokeOnCancellation { task.cancel() }
            }
        }
    } finally {
        NSFileManager.defaultManager.removeItemAtPath(path, null)
    }
}
