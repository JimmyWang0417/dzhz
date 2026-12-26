package com.xjtu.toolbox.harmony

import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.withFrameNanos
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.serialization.encodeToString
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.interop.ArkUIView
import androidx.compose.ui.napi.js
import com.xjtu.toolbox.agent.NativeRiveSurface
import com.xjtu.toolbox.agent.PidaiRigContract
import com.xjtu.toolbox.agent.PidaiRigSink
import com.xjtu.toolbox.platform.readRawFileBytes
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.IO
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/** Thin HarmonyOS [NativeRiveSurface] forwarding commands to the domain-agnostic ArkTS texture slot. */
internal object OhosRiveSurface : NativeRiveSurface {
    private class Session(
        val token: Int,
        val scope: CoroutineScope,
        val onReady: (Map<String, PidaiRigContract.Kind?>, PidaiRigSink) -> Unit,
        val onFailed: () -> Unit,
    ) {
        private val inputs = FrameInputs { values ->
            Host.post("riveNumber", token.toString(), Json.encodeToString(values))
        }
        private var frame: Job? = null

        fun number(name: String, value: Float) {
            if (inputs.number(name, value)) frame = scope.launch {
                withFrameNanos { inputs.flush() }
            }
        }

        fun flush() {
            frame?.cancel()
            frame = null
            inputs.flush()
        }
    }

    private val sessions = mutableMapOf<Int, Session>()

    override suspend fun loadStillBytes(path: String): ByteArray? = withContext(Dispatchers.IO) {
        readRawFileBytes(path)
    }

    fun receive(token: Int, event: Int, payload: String) {
        val session = sessions[token] ?: return
        when (event) {
            80 -> {
                val schema = runCatching {
                    val obj = Json.parseToJsonElement(payload) as? JsonObject ?: return@runCatching null
                    obj.entries.associate { (k, v) ->
                        val kind = when ((v as? JsonPrimitive)?.content) {
                            "NUMBER" -> PidaiRigContract.Kind.NUMBER
                            "TRIGGER" -> PidaiRigContract.Kind.TRIGGER
                            else -> null
                        }
                        k to kind
                    }
                }.getOrNull()
                if (schema == null) {
                    session.onFailed()
                    return
                }
                val sink = object : PidaiRigSink {
                    override fun number(name: String, value: Float) {
                        if (sessions[token] === session) session.number(name, value)
                    }

                    override fun fire(name: String) {
                        if (sessions[token] !== session) return
                        session.flush()
                        Host.post("riveTrigger", token.toString(), buildJsonObject {
                            put("name", name)
                        }.toString())
                    }
                }
                session.onReady(schema, sink)
            }
            81 -> session.onFailed()
        }
    }

    fun detach() {
        sessions.values.forEach { it.flush() }
        sessions.clear()
    }

    @Composable
    override fun Surface(
        assetPath: String,
        viewModelName: String,
        playing: Boolean,
        modifier: Modifier,
        onReady: (schema: Map<String, PidaiRigContract.Kind?>, sink: PidaiRigSink) -> Unit,
        onFailed: () -> Unit,
    ) {
        val token = remember { Host.newSignalId() }
        val ready by rememberUpdatedState(onReady)
        val fail by rememberUpdatedState(onFailed)
        val parameters = remember(token, assetPath, viewModelName) {
            js {
                "token"(token)
                "assetPath"(assetPath)
                "viewModelName"(viewModelName)
            }
        }
        val scope = rememberCoroutineScope()
        DisposableEffect(token) {
            sessions[token] = Session(token, scope,
                onReady = { schema, sink -> ready(schema, sink) },
                onFailed = { fail() },
            )
            onDispose {
                sessions.remove(token)?.flush()
                Host.post("riveDispose", token.toString())
            }
        }
        LaunchedEffect(token, playing) {
            sessions[token]?.flush()
            Host.post("rivePlaying", token.toString(), if (playing) "1" else "0")
        }
        ArkUIView(
            name = "DzhzRiveSurface",
            modifier = modifier,
            parameter = parameters,
            background = Color.Transparent,
            interactive = false,
            stopPropagation = false,
        )
    }
}
