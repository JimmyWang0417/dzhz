package com.xjtu.toolbox.termreport

import android.media.AudioAttributes
import android.media.MediaPlayer
import androidx.compose.runtime.Composable
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.net.HttpURLConnection
import java.net.URL

private suspend fun redirect(url: String) = withContext(Dispatchers.IO) {
    val connection = URL(url).openConnection() as HttpURLConnection
    try {
        connection.instanceFollowRedirects = false
        connection.useCaches = false
        connection.connectTimeout = 8000
        connection.readTimeout = 8000
        connection.responseCode to connection.getHeaderField("Location")
    } finally {
        connection.disconnect()
    }
}

private class AndroidMusicOutput : MusicOutput {
    private val player = MediaPlayer()

    override fun prepare(url: String, ready: () -> Unit, failed: () -> Unit) {
        player.setAudioAttributes(AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA)
            .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC).build())
        player.isLooping = true
        player.setOnPreparedListener { ready() }
        player.setOnErrorListener { _, _, _ -> failed(); true }
        player.setDataSource(url)
        player.prepareAsync()
    }

    override fun output(play: Boolean, volume: Float) {
        player.setVolume(volume, volume)
        if (play && !player.isPlaying) player.start()
        if (!play && player.isPlaying) player.pause()
    }

    override fun release() {
        player.setOnPreparedListener(null)
        player.setOnErrorListener(null)
        player.release()
    }
}

@Composable
internal fun BackgroundMusic(
    songId: Long, playing: Boolean, onStateChange: (MusicState) -> Unit, onFailed: () -> Unit,
) = ReportMusic(songId, playing, onStateChange, onFailed, ::redirect, ::AndroidMusicOutput)
