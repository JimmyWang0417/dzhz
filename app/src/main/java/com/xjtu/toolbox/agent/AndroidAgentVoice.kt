package com.xjtu.toolbox.agent

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.pm.PackageManager
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.platform.LocalContext
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.xjtu.toolbox.core.net.createToolboxClient
import com.xjtu.toolbox.platform.showBriefMessage
import io.ktor.client.HttpClient
import io.ktor.client.plugins.HttpTimeout
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.isActive
import kotlinx.coroutines.withContext

/** 识别只发一次：不跟重定向，免得把 Key 带去别处。 */
private val speechClient: HttpClient by lazy {
    createToolboxClient().config {
        followRedirects = false
        install(HttpTimeout)
    }
}

@Composable
internal fun rememberAndroidAgentVoiceInput(): AgentVoiceInput {
    val context = LocalContext.current.applicationContext
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val scope = rememberCoroutineScope()
    val permission = remember(context) { AndroidSpeechPermission(context) }
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission(), permission::complete)
    permission.request = { launcher.launch(Manifest.permission.RECORD_AUDIO) }
    val voice = remember(permission, lifecycle) {
        MobileAgentVoice(scope, permission::ensure, SpeechCapture(::recordSpeech),
            { apiKey, wav -> speechClient.requestSpeechTranscript(apiKey, wav) },
            available = { lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED) },
            notify = ::showBriefMessage,
        )
    }
    DisposableEffect(voice, lifecycle) {
        val observer = LifecycleEventObserver { _, event -> if (event == Lifecycle.Event.ON_STOP) voice.discard() }
        lifecycle.addObserver(observer)
        onDispose {
            lifecycle.removeObserver(observer)
            voice.discard()
        }
    }
    return voice
}

private class AndroidSpeechPermission(private val context: Context) {
    var request: () -> Unit = {}
    private var pending: CompletableDeferred<SpeechPermission>? = null

    suspend fun ensure(): SpeechPermission {
        if (ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED) {
            return SpeechPermission.GRANTED
        }
        if (pending != null) return SpeechPermission.CANCELLED
        val result = CompletableDeferred<SpeechPermission>()
        pending = result
        try {
            request()
        } catch (failure: Exception) {
            pending = null
            throw failure
        }
        return result.await()
    }

    fun complete(granted: Boolean) {
        val result = pending
        pending = null
        result?.complete(if (granted) SpeechPermission.GRANTED_NOW else SpeechPermission.DENIED)
    }
}

@SuppressLint("MissingPermission")
private suspend fun recordSpeech(stop: Deferred<Unit>, receive: (ByteArray, Int) -> Boolean): Boolean =
    withContext(Dispatchers.IO) {
        val rate = SpeechPcm.SAMPLE_RATE
        val channel = AudioFormat.CHANNEL_IN_MONO
        val format = AudioFormat.ENCODING_PCM_16BIT
        val minBuffer = AudioRecord.getMinBufferSize(rate, channel, format)
        if (minBuffer <= 0) return@withContext false
        val recorder = runCatching {
            AudioRecord(MediaRecorder.AudioSource.VOICE_RECOGNITION, rate, channel, format, minBuffer * 2)
        }.getOrNull() ?: return@withContext false
        val chunk = ByteArray(minBuffer)
        try {
            if (recorder.state != AudioRecord.STATE_INITIALIZED) return@withContext false
            if (stop.isCompleted) return@withContext true
            recorder.startRecording()
            if (recorder.recordingState != AudioRecord.RECORDSTATE_RECORDING) return@withContext false
            while (isActive && !stop.isCompleted) {
                val count = recorder.read(chunk, 0, chunk.size)
                if (count < 0) return@withContext false
                if (!receive(chunk, count)) break
            }
            true
        } finally {
            runCatching { recorder.stop() }
            recorder.release()
            chunk.fill(0)
        }
    }
