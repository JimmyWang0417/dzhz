@file:OptIn(kotlinx.cinterop.ExperimentalForeignApi::class, kotlinx.coroutines.InternalCoroutinesApi::class)

package com.xjtu.toolbox.harmony

import com.xjtu.toolbox.agent.SpeechCapture
import com.xjtu.toolbox.agent.SpeechPcm
import com.xjtu.toolbox.agent.SpeechPermission
import kotlinx.cinterop.*
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.internal.SynchronizedObject
import kotlinx.coroutines.internal.synchronized
import kotlinx.coroutines.selects.select
import kotlinx.coroutines.withContext
import platform.AudioKit.OHAudio.*

internal suspend fun microphonePermission(): SpeechPermission = when (Host.call("microphonePermission", "")) {
    "granted" -> SpeechPermission.GRANTED
    "grantedNow" -> SpeechPermission.GRANTED_NOW
    "denied" -> SpeechPermission.DENIED
    else -> SpeechPermission.CANCELLED
}

internal val systemSpeechCapture = SpeechCapture { stop, receive ->
    withContext(Dispatchers.Default) { readMicrophone(stop, receive) }
}

private class SpeechStream(val stop: Deferred<Unit>, val receive: (ByteArray, Int) -> Boolean) {
    val complete = CompletableDeferred<Boolean>()

    fun read(buffer: CPointer<ByteVar>, size: Int) {
        if (stop.isCompleted || complete.isCompleted) return
        // The SDK owns this memory. Keep one temporary copy for the shared accumulator.
        val chunk = buffer.readBytes(size)
        try {
            if (!receive(chunk, chunk.size)) complete.complete(true)
        } finally {
            chunk.fill(0)
        }
    }
}

// A token, not a native reference to a Kotlin object. Late callbacks find no owner after retirement.
private object SpeechStreams {
    private val lock = SynchronizedObject()
    private var lastId = 0L
    private var active: Pair<Long, SpeechStream>? = null

    fun register(stream: SpeechStream): Long? = synchronized(lock) {
        if (active != null) null else (++lastId).also { active = it to stream }
    }

    fun onStream(token: COpaquePointer?, block: (SpeechStream) -> Unit) = synchronized(lock) {
        active?.takeIf { it.first == token?.rawValue?.toLong() }?.second?.let(block)
    }

    fun retire(id: Long) = synchronized(lock) {
        if (active?.first == id) active = null
    }
}

private suspend fun readMicrophone(stop: Deferred<Unit>, receive: (ByteArray, Int) -> Boolean): Boolean {
    if (stop.isCompleted) return true
    val capture = SpeechStream(stop, receive)
    val id = SpeechStreams.register(capture) ?: return false
    var recorder: CPointer<OH_AudioCapturer>? = null
    try {
        recorder = makeCapturer(id) ?: return false
        currentCoroutineContext().ensureActive()
        if (stop.isCompleted) return true
        if (OH_AudioCapturer_Start(recorder) != AUDIOSTREAM_SUCCESS) return false
        return select {
            capture.complete.onAwait { it }
            stop.onAwait { true }
        }
    } finally {
        // Stop callbacks from touching the shared buffer before stopping or releasing the device.
        capture.complete.complete(false)
        try {
            recorder?.let {
                OH_AudioCapturer_Stop(it)
                OH_AudioCapturer_Release(it)
            }
        } finally {
            SpeechStreams.retire(id)
        }
    }
}

private fun makeCapturer(id: Long): CPointer<OH_AudioCapturer>? = memScoped {
    val output = alloc<CPointerVar<OH_AudioStreamBuilder>>()
    if (OH_AudioStreamBuilder_Create(output.ptr, AUDIOSTREAM_TYPE_CAPTURER) != AUDIOSTREAM_SUCCESS) return null
    val builder = output.value ?: return null
    try {
        val callbacks = alloc<OH_AudioCapturer_Callbacks>()
        callbacks.OH_AudioCapturer_OnReadData = staticCFunction { _, token, buffer, size ->
            atNativeBoundary(-1) {
                SpeechStreams.onStream(token) { stream ->
                    try {
                        if (buffer != null && size in 2..SpeechPcm.MAX_BYTES && size % 2 == 0) {
                            stream.read(buffer.reinterpret(), size)
                        } else {
                            stream.complete.complete(false)
                        }
                    } catch (_: Throwable) {
                        stream.complete.complete(false)
                    }
                }
                0
            }
        }
        callbacks.OH_AudioCapturer_OnStreamEvent = null
        callbacks.OH_AudioCapturer_OnInterruptEvent = staticCFunction { _, token, _, hint ->
            atNativeBoundary(-1) {
                if (hint == AUDIOSTREAM_INTERRUPT_HINT_PAUSE || hint == AUDIOSTREAM_INTERRUPT_HINT_STOP) {
                    SpeechStreams.onStream(token) { it.complete.complete(false) }
                }
                0
            }
        }
        callbacks.OH_AudioCapturer_OnError = staticCFunction { _, token, _ ->
            atNativeBoundary(-1) {
                SpeechStreams.onStream(token) { it.complete.complete(false) }
                0
            }
        }
        val recorder = alloc<CPointerVar<OH_AudioCapturer>>()
        if (OH_AudioStreamBuilder_SetSamplingRate(builder, SpeechPcm.SAMPLE_RATE) != AUDIOSTREAM_SUCCESS ||
            OH_AudioStreamBuilder_SetChannelCount(builder, 1) != AUDIOSTREAM_SUCCESS ||
            OH_AudioStreamBuilder_SetSampleFormat(builder, AUDIOSTREAM_SAMPLE_S16LE) != AUDIOSTREAM_SUCCESS ||
            OH_AudioStreamBuilder_SetCapturerInfo(builder, AUDIOSTREAM_SOURCE_TYPE_VOICE_RECOGNITION) != AUDIOSTREAM_SUCCESS ||
            OH_AudioStreamBuilder_SetCapturerCallback(builder, callbacks.readValue(), id.toCPointer<ByteVar>()) != AUDIOSTREAM_SUCCESS ||
            OH_AudioStreamBuilder_GenerateCapturer(builder, recorder.ptr) != AUDIOSTREAM_SUCCESS
        ) return null
        recorder.value
    } finally {
        OH_AudioStreamBuilder_Destroy(builder)
    }
}

internal fun speechPreferences(accountId: String) = com.xjtu.toolbox.platform.keyValueStore(
    "speech_input_" + com.xjtu.toolbox.auth.casSha256(accountId.encodeToByteArray()).toHexString(),
)

internal suspend fun transcribeOffline(wav: ByteArray): Result<String> = withContext(Dispatchers.Default) {
    try {
        val step = SpeechPcm.segmentBytes(wav.size - 44, 55)
        val text = StringBuilder()
        for (start in 44 until wav.size step step) {
            currentCoroutineContext().ensureActive()
            val pcm = kotlin.io.encoding.Base64.encode(wav, start, minOf(wav.size, start + step))
            text.append(Host.call("speechLocal", "", pcm))
        }
        Result.success(text.toString())
    } catch (cancelled: kotlinx.coroutines.CancellationException) {
        throw cancelled
    } catch (_: Exception) {
        Result.failure(IllegalStateException("本机识别未完成，请检查系统中文语音支持或重试。录音未上传。"))
    }
}
