package com.xjtu.toolbox.agent

import com.xjtu.toolbox.platform.keyValueStoreRootOverride
import com.xjtu.toolbox.settings.SettingsStore
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class PidaiVoiceOptOutTest {
    @Test
    fun transcriptFromBeforeOptOutIsDiscardedAfterReenabling() {
        val originalRoot = keyValueStoreRootOverride
        val root = Files.createTempDirectory("pidai-voice-opt-out").toFile()
        keyValueStoreRootOverride = root
        try {
            val settings = SettingsStore()
            val voice = DeferredVoice()
            val stage = PidaiStage(
                voice = voice,
                env = object : PidaiStageEnv {
                    override fun voiceKey() = "test"
                },
                routeTitle = { null },
                pageKey = { null },
            )
            var opened = false
            stage.holdStart { opened = true }

            settings.agentEnabled = false
            stage.hover = false
            stage.holdEnd(cancel = true)
            settings.agentEnabled = true
            voice.complete()

            assertFalse(opened)
            assertFalse(AgentPendingPrompt.waiting)

            stage.holdStart { opened = true }
            voice.complete()
            assertTrue(opened)
            assertTrue(AgentPendingPrompt.waiting)
        } finally {
            AgentPendingPrompt.consume()
            keyValueStoreRootOverride = originalRoot
            root.deleteRecursively()
        }
    }

    @Test
    fun offlineVoiceStartsEvenWhenApiKeyIsBlank() {
        val originalRoot = keyValueStoreRootOverride
        val root = Files.createTempDirectory("pidai-offline-voice").toFile()
        keyValueStoreRootOverride = root
        try {
            val voice = DeferredVoice()
            val stage = PidaiStage(
                voice = voice,
                env = object : PidaiStageEnv {
                    override fun voiceKey() = ""
                    override fun offlineVoiceAvailable() = true
                },
                routeTitle = { null },
                pageKey = { null },
            )
            var opened = false
            stage.holdStart { opened = true }
            assertFalse(opened)
            voice.complete()
            assertTrue(opened)
            assertTrue(AgentPendingPrompt.waiting)
        } finally {
            AgentPendingPrompt.consume()
            keyValueStoreRootOverride = originalRoot
            root.deleteRecursively()
        }
    }

    private class DeferredVoice : AgentVoiceInput {
        override val phase: VoicePhase get() = VoicePhase.IDLE
        private var pending: ((String) -> Unit)? = null

        override fun toggle(apiKey: String, onText: (String) -> Unit) {
            pending = onText
        }

        fun complete() {
            val callback = checkNotNull(pending)
            pending = null
            callback("transcript")
        }
    }
}
