package com.xjtu.toolbox.agent

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Job
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

enum class SpeechPermission { GRANTED, GRANTED_NOW, DENIED, CANCELLED }

/** Pass PCM chunks in order. Return only after they can no longer arrive and the microphone is released. */
fun interface SpeechCapture {
    suspend fun record(stop: Deferred<Unit>, receive: (ByteArray, Int) -> Boolean): Boolean
}

/** The mobile input flow. State and gesture events are owned by the UI thread. */
class MobileAgentVoice(
    private val scope: CoroutineScope,
    private val permission: suspend () -> SpeechPermission,
    private val capture: SpeechCapture,
    private val recognize: suspend (String, ByteArray) -> Result<String>,
    private val available: () -> Boolean,
    private val notify: (String) -> Unit,
    override val autoSendTranscript: Boolean = true,
    private val offlineRecognizer: () -> (suspend (ByteArray) -> Result<String>)? = { null },
) : AgentVoiceInput {
    override var phase by mutableStateOf(VoicePhase.IDLE)
        private set
    override var level by mutableFloatStateOf(0f)
        private set

    private class Press(val hold: Boolean) {
        val stop = CompletableDeferred<Unit>()
        var released = false
    }

    private var work: Job? = null
    private var press: Press? = null

    override fun begin(apiKey: String, onText: (String) -> Unit) = start(apiKey, onText, hold = true)

    override fun toggle(apiKey: String, onText: (String) -> Unit) {
        when (phase) {
            VoicePhase.RECORDING -> end()
            VoicePhase.IDLE -> start(apiKey, onText, hold = false)
            VoicePhase.TRANSCRIBING -> Unit
        }
    }

    override fun end(cancel: Boolean) {
        val current = press ?: return
        if (cancel) {
            discard()
        } else if (phase != VoicePhase.TRANSCRIBING) {
            current.released = true
            current.stop.complete(Unit)
        }
    }

    fun discard() {
        press?.stop?.complete(Unit)
        work?.cancel()
        phase = VoicePhase.IDLE
        level = 0f
    }

    private fun start(apiKey: String, onText: (String) -> Unit, hold: Boolean) {
        val local = offlineRecognizer()
        if ((local == null && apiKey.isBlank()) || !available() || work?.isCompleted == false) return
        val current = Press(hold)
        press = current
        work = scope.launch(start = CoroutineStart.LAZY) {
            try {
                when (permission()) {
                    SpeechPermission.GRANTED -> Unit
                    SpeechPermission.GRANTED_NOW -> if (current.hold) {
                        if (available()) notify("可以了，按住小岱说话")
                        return@launch
                    }
                    SpeechPermission.DENIED -> {
                        if (available()) notify("没有麦克风权限，无法语音输入")
                        return@launch
                    }
                    SpeechPermission.CANCELLED -> return@launch
                }
                currentCoroutineContext().ensureActive()
                if (!available() || current.released) return@launch
                recordAndRecognize(current, apiKey, onText, local)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                if (available()) notify("语音输入失败，请重试")
            } finally {
                press = null
                phase = VoicePhase.IDLE
                level = 0f
            }
        }
        work?.start()
    }

    private suspend fun recordAndRecognize(
        current: Press, apiKey: String, onText: (String) -> Unit,
        local: (suspend (ByteArray) -> Result<String>)?,
    ) {
        // Allocated only once recording has been approved. Each platform stops and joins its producer.
        val pcm = ByteArray(SpeechPcm.MAX_BYTES)
        var size = 0
        phase = VoicePhase.RECORDING
        try {
            val captured = withTimeoutOrNull(SpeechPcm.MAX_SECONDS * 1_000L) {
                capture.record(current.stop) { samples, length ->
                    val copied = minOf(length, pcm.size - size)
                    samples.copyInto(pcm, size, endIndex = copied)
                    size += copied
                    if (!current.stop.isCompleted) level = SpeechPcm.level(samples, copied, level)
                    size < pcm.size
                }
            }
            level = 0f
            currentCoroutineContext().ensureActive()
            if (!available()) return
            when {
                captured == false -> { notify("麦克风被占用或不可用"); return }
                captured == null || (!autoSendTranscript && !current.released) -> {
                    notify("录音已达到时长上限，请重新按住说话")
                    return
                }
                size < SpeechPcm.SAMPLE_RATE -> { notify("说话时间太短"); return }
            }
            phase = VoicePhase.TRANSCRIBING
            val wav = SpeechPcm.wav(pcm, size = size)
            try {
                val result = if (local != null) local(wav) else recognize(apiKey, wav)
                currentCoroutineContext().ensureActive()
                if (!available()) return
                result.onSuccess { text ->
                    if (text.isBlank()) notify("没听清，再说一次") else onText(text)
                }.onFailure { failure ->
                    if (failure is CancellationException) throw failure
                    notify(failure.message ?: "识别失败")
                }
            } finally {
                wav.fill(0)
            }
        } finally {
            pcm.fill(0)
        }
    }
}
