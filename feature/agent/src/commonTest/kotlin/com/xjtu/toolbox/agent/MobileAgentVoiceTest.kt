package com.xjtu.toolbox.agent

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest

@OptIn(ExperimentalCoroutinesApi::class)
class MobileAgentVoiceTest {
    private class Fixture(scope: TestScope) {
        var consent: suspend () -> SpeechPermission = { SpeechPermission.GRANTED }
        var available = true
        var local: (suspend (ByteArray) -> Result<String>)? = null
        var recordings = 0
        var releases = 0
        var recognitions = 0
        var interrupt = false
        var holdResult: CompletableDeferred<Unit>? = null
        val messages = mutableListOf<String>()
        val transcripts = mutableListOf<String>()
        val voice = MobileAgentVoice(
            scope, { consent() },
            SpeechCapture { stop, receive ->
                recordings++
                try {
                    receive(ByteArray(SpeechPcm.SAMPLE_RATE) { 1 }, SpeechPcm.SAMPLE_RATE)
                    if (interrupt) false else { stop.await(); true }
                } finally {
                    releases++
                }
            },
            { _, data ->
                assertEquals(44 + SpeechPcm.SAMPLE_RATE, data.size)
                assertEquals(1.toByte(), data.last())
                assertEquals(recordings, releases)
                recognitions++
                holdResult?.await()
                Result.success("合成语音")
            },
            available = { available },
            notify = messages::add,
            autoSendTranscript = false,
            offlineRecognizer = { local },
        )

        fun start() = voice.begin("synthetic", transcripts::add)
    }

    @Test
    fun recognizesAfterReleaseAndKeepsResultInDraft() = runTest {
        val fixture = Fixture(this)
        fixture.start()
        runCurrent()
        assertEquals(VoicePhase.RECORDING, fixture.voice.phase)
        assertEquals(0, fixture.recognitions)
        fixture.voice.end()
        runCurrent()
        assertEquals(listOf("合成语音"), fixture.transcripts)
        assertEquals(VoicePhase.IDLE, fixture.voice.phase)
        assertEquals(0f, fixture.voice.level)
    }

    @Test
    fun firstPermissionOnLongPressRequiresAnotherGesture() = runTest {
        val fixture = Fixture(this)
        fixture.consent = { SpeechPermission.GRANTED_NOW }
        fixture.start()
        runCurrent()
        assertEquals(0, fixture.recordings)
        assertEquals(listOf("可以了，按住小岱说话"), fixture.messages)
        fixture.consent = { SpeechPermission.GRANTED }
        fixture.start()
        runCurrent()
        fixture.voice.end()
        runCurrent()
        assertEquals(1, fixture.recordings)
        assertEquals(1, fixture.recognitions)
    }

    @Test
    fun deniedAndLatePermissionNeverStartCapture() = runTest {
        val fixture = Fixture(this)
        fixture.consent = { SpeechPermission.DENIED }
        fixture.start()
        runCurrent()
        assertTrue(fixture.messages.single().contains("没有麦克风权限"))
        val permission = CompletableDeferred<SpeechPermission>()
        fixture.consent = { permission.await() }
        fixture.start()
        runCurrent()
        fixture.voice.end()
        permission.complete(SpeechPermission.GRANTED)
        runCurrent()
        assertEquals(0, fixture.recordings)
    }

    @Test
    fun cancelsCaptureOnDiscardOrGestureCancellation() = runTest {
        val fixture = Fixture(this)
        fixture.start()
        runCurrent()
        fixture.voice.end(cancel = true)
        runCurrent()
        fixture.start()
        runCurrent()
        fixture.available = false
        fixture.voice.discard()
        runCurrent()
        assertEquals(2, fixture.releases)
        assertEquals(0, fixture.recognitions)
    }

    @Test
    fun audioInterruptAndRecordingTimeoutNeverSubmit() = runTest {
        val fixture = Fixture(this)
        fixture.interrupt = true
        fixture.start()
        runCurrent()
        fixture.interrupt = false
        fixture.start()
        runCurrent()
        advanceTimeBy(SpeechPcm.MAX_SECONDS * 1_000L + 1)
        assertEquals(2, fixture.releases)
        assertEquals(0, fixture.recognitions)
        assertEquals(listOf("麦克风被占用或不可用", "录音已达到时长上限，请重新按住说话"), fixture.messages)
    }

    @Test
    fun switchingOwnerDuringRecognitionDropsResult() = runTest {
        val fixture = Fixture(this)
        fixture.holdResult = CompletableDeferred()
        fixture.start()
        runCurrent()
        fixture.voice.end()
        runCurrent()
        assertEquals(VoicePhase.TRANSCRIBING, fixture.voice.phase)
        fixture.available = false
        fixture.voice.discard()
        fixture.holdResult?.complete(Unit)
        runCurrent()
        assertTrue(fixture.transcripts.isEmpty())
    }

    @Test
    fun localWithoutKeyKeepsChoiceForPressAndNeverFallsBack() = runTest {
        val f = Fixture(this)
        f.local = { Result.success("离线") }
        f.voice.begin("", f.transcripts::add)
        runCurrent()
        f.local = null
        f.voice.end()
        runCurrent()
        assertEquals(listOf("离线"), f.transcripts)
        f.local = { Result.failure(IllegalStateException("未支持")) }
        f.start()
        runCurrent()
        f.voice.end()
        runCurrent()
        assertEquals(0, f.recognitions)
        assertEquals(listOf("未支持"), f.messages)
    }

    @Test
    fun longAudioIsBalancedAndNeverExceedsTheEngineLimit() {
        for (seconds in 1..115) {
            val bytes = seconds * 32000
            val step = SpeechPcm.segmentBytes(bytes, 55)
            assertEquals(0, step % 1280)
            assertTrue(step <= 55 * 32000)
            val sizes = (0 until bytes step step).map { minOf(step, bytes - it) }
            assertEquals(bytes, sizes.sum())
            assertTrue(sizes.max() - sizes.min() < 3 * 1280)
        }
    }
}
