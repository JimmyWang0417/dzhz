package com.xjtu.toolbox.termreport

import kotlin.test.*
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.*

@OptIn(ExperimentalCoroutinesApi::class)
class ReportMusicTest {
    private val url = "https://m8.music.126.net/a.mp3?sig=%2Bxyz"
    private class Fake : MusicOutput {
        lateinit var ready: () -> Unit
        lateinit var fail: () -> Unit
        var released = 0
        val outputs = mutableListOf<Pair<Boolean, Float>>()
        override fun prepare(url: String, ready: () -> Unit, failed: () -> Unit) {
            this.ready = ready
            fail = failed
        }
        override fun output(play: Boolean, volume: Float) { outputs += play to volume }
        override fun release() { released++ }
    }

    @Test fun onlyExpectedRedirects() = runTest {
        for (song in listOf(TERM_SONG_ID, YEAR_SONG_ID)) {
            assertEquals(url, songLocation(song) {
                assertEquals("https://music.163.com/song/media/outer/url?id=$song.mp3", it)
                302 to url.replace("https:", "http:")
            })
        }
        assertNull(songLocation(0) { error("unexpected request") })
        for (status in listOf(200, 304, 404)) assertNull(songLocation(TERM_SONG_ID) { status to url })
        for (bad in listOf("music.126.net.example", "badmusic.126.net", "music.126.net@other",
            "music.126.net:80", "other/?music.126.net", "other\\music.126.net")) {
            assertNull(songLocation(YEAR_SONG_ID) { 302 to url.replace("m8.music.126.net", bad) })
        }
        assertNull(songLocation(YEAR_SONG_ID) { 302 to url.replace("a.mp3", "404.html?x=.mp3") })
    }

    @Test fun foregroundFadesPausesAndReusesPlayer() = runTest {
        val enabled = MutableStateFlow(false)
        val player = Fake()
        var count = 0
        val job = launch {
            playReportMusic(TERM_SONG_ID, enabled, { count++; 302 to url }, { player }, {}, { fail() })
        }
        runCurrent()
        assertEquals(0, count)
        enabled.value = true
        runCurrent()
        player.ready()
        advanceTimeBy(200)
        enabled.value = false
        advanceTimeBy(2000)
        assertEquals(false to 0f, player.outputs.last())
        enabled.value = true
        advanceTimeBy(1500)
        assertEquals(true to 0.6f, player.outputs.last())
        assertEquals(1, count)
        job.cancelAndJoin()
        player.fail()
        assertEquals(1, player.released)
    }

    @Test fun interruptedPreparationIgnoresLateCallbacks() = runTest {
        val enabled = MutableStateFlow(true)
        val player = Fake()
        val job = launch {
            playReportMusic(YEAR_SONG_ID, enabled, { 302 to url }, { player }, {}, { fail() })
        }
        runCurrent()
        enabled.value = false
        runCurrent()
        player.ready()
        player.fail()
        job.cancelAndJoin()
        assertTrue(player.outputs.isEmpty())
        assertEquals(1, player.released)
    }

    @Test fun failedPreparationReleasesOnce() = runTest {
        val player = Fake()
        var failures = 0
        val job = launch {
            playReportMusic(YEAR_SONG_ID, MutableStateFlow(true), { 302 to url }, { player }, {}, { failures++ })
        }
        runCurrent()
        player.fail()
        job.join()
        assertEquals(1, failures)
        assertEquals(1, player.released)
    }

    @Test fun errorDuringFadeStopsAndDoesNotRestart() = runTest {
        val player = Fake()
        var failures = 0
        val job = launch {
            playReportMusic(YEAR_SONG_ID, MutableStateFlow(true), { 302 to url }, { player }, {}, { failures++ })
        }
        runCurrent()
        player.ready()
        advanceTimeBy(100)
        val before = player.outputs.size
        player.fail()
        job.join()
        assertEquals(before, player.outputs.size)
        assertEquals(1, failures)
        assertEquals(1, player.released)
    }
}
