package com.xjtu.toolbox.agent

import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class VoiceTranscriptTest {
    @Test fun onlyTheSpokenMessagePlaysAndOnlyOnce() {
        VoiceTranscript.heard(" 明天有什么课 ")
        assertFalse(VoiceTranscript.take("别的一句"))
        assertTrue(VoiceTranscript.take("明天有什么课"))
        assertFalse(VoiceTranscript.take("明天有什么课"))
    }

    @Test fun textTypedBeforeSpeakingCountsToo() {
        VoiceTranscript.heard("第五节在哪")
        assertTrue(VoiceTranscript.take("帮我看看 第五节在哪"))
    }

    @Test fun nothingHeardMeansNothingToPlay() {
        VoiceTranscript.heard("  ")
        assertFalse(VoiceTranscript.take("随便一句"))
    }
}
