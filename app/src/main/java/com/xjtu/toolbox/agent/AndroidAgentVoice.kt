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
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.core.content.ContextCompat
import com.xjtu.toolbox.core.net.createToolboxClient
import io.ktor.client.HttpClient
import io.ktor.client.plugins.HttpTimeout
import java.io.ByteArrayOutputStream
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import com.xjtu.toolbox.app.l10n.AppStrings

/** 识别只发一次：不跟重定向，免得把 Key 带去别处。 */
private val speechClient: HttpClient by lazy {
    createToolboxClient().config {
        followRedirects = false
        install(HttpTimeout)
    }
}

/** 语音输入在这一端的实现：AudioRecord 录 16k 单声道 PCM，停下后整段交给 [requestSpeechTranscript]。 */
@Composable
internal fun rememberAndroidAgentVoiceInput(): AgentVoiceInput {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val voice = remember { AndroidAgentVoice(context.applicationContext, scope) }
    val permission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (granted) voice.resumePending() else voice.dropPending(AppStrings.current.agentVoiceNoMicPerm)
    }
    voice.requestPermission = { permission.launch(Manifest.permission.RECORD_AUDIO) }
    return voice
}

private class AndroidAgentVoice(private val context: Context, private val scope: CoroutineScope) : AgentVoiceInput {
    override var phase by mutableStateOf(VoicePhase.IDLE)
        private set

    override var level by mutableFloatStateOf(0f)
        private set

    var requestPermission: () -> Unit = {}
    private var pending: Pair<String, (String) -> Unit>? = null
    /** 按住说时没权限：申请回来不自动开录，只提示再按一次。 */
    private var holdAsked = false
    private var recording: Job? = null
    @Volatile private var stopRequested = false
    @Volatile private var cancelRequested = false

    override fun begin(apiKey: String, onText: (String) -> Unit) {
        if (phase != VoicePhase.IDLE) return
        if (ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED) {
            start(apiKey, onText)
        } else {
            holdAsked = true
            requestPermission()
        }
    }

    override fun end(cancel: Boolean) {
        if (phase != VoicePhase.RECORDING) return
        cancelRequested = cancel
        stopRequested = true
    }

    override fun toggle(apiKey: String, onText: (String) -> Unit) {
        when (phase) {
            VoicePhase.RECORDING -> stopRequested = true
            VoicePhase.TRANSCRIBING -> Unit
            VoicePhase.IDLE -> {
                if (ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED) {
                    start(apiKey, onText)
                } else {
                    pending = apiKey to onText
                    requestPermission()
                }
            }
        }
    }

    fun resumePending() {
        if (holdAsked) {
            holdAsked = false
            toast(AppStrings.current.agentVoiceReady)
            return
        }
        pending?.let { (key, onText) -> start(key, onText) }
        pending = null
    }

    fun dropPending(message: String) {
        holdAsked = false
        pending = null
        toast(message)
    }

    @SuppressLint("MissingPermission") // 调用前已查过权限
    private fun start(apiKey: String, onText: (String) -> Unit) {
        if (recording?.isActive == true) return
        stopRequested = false
        cancelRequested = false
        phase = VoicePhase.RECORDING
        recording = scope.launch {
            val pcm = record()
            level = 0f
            if (pcm == null) {
                phase = VoicePhase.IDLE
                toast(AppStrings.current.agentVoiceMicBusy)
                return@launch
            }
            if (cancelRequested) {
                phase = VoicePhase.IDLE
                return@launch
            }
            // 不到半秒多半是误触
            if (pcm.size < SpeechPcm.SAMPLE_RATE) {
                phase = VoicePhase.IDLE
                toast(AppStrings.current.agentVoiceTooShort)
                return@launch
            }
            phase = VoicePhase.TRANSCRIBING
            speechClient.requestSpeechTranscript(apiKey, SpeechPcm.wav(pcm))
                .onSuccess { text -> if (text.isBlank()) toast(AppStrings.current.agentVoiceUnclear) else onText(text) }
                .onFailure { toast(it.message ?: AppStrings.current.agentVoiceFailed) }
            phase = VoicePhase.IDLE
        }
    }

    /** 录到再点一下或到时长上限；打不开麦克风返回 null。 */
    @SuppressLint("MissingPermission")
    private suspend fun record(): ByteArray? = withContext(Dispatchers.IO) {
        val minBuffer = AudioRecord.getMinBufferSize(SpeechPcm.SAMPLE_RATE, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT)
        if (minBuffer <= 0) return@withContext null
        val recorder = runCatching {
            AudioRecord(
                MediaRecorder.AudioSource.VOICE_RECOGNITION, SpeechPcm.SAMPLE_RATE,
                AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT, minBuffer * 2,
            )
        }.getOrNull()?.takeIf { it.state == AudioRecord.STATE_INITIALIZED } ?: return@withContext null
        val out = ByteArrayOutputStream()
        val buffer = ByteArray(minBuffer)
        try {
            recorder.startRecording()
            if (recorder.recordingState != AudioRecord.RECORDSTATE_RECORDING) return@withContext null
            var smooth = 0f
            while (isActive && !stopRequested && out.size() < SpeechPcm.MAX_BYTES) {
                val n = recorder.read(buffer, 0, buffer.size)
                if (n < 0) break
                out.write(buffer, 0, n)
                smooth = SpeechPcm.level(buffer, n, smooth)
                level = smooth
            }
        } finally {
            runCatching { recorder.stop() }
            recorder.release()
        }
        out.toByteArray()
    }

    private fun toast(message: String) = com.xjtu.toolbox.platform.showBriefMessage(message)
}
