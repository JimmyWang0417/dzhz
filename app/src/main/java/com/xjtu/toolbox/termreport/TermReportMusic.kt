package com.xjtu.toolbox.termreport

import android.media.AudioAttributes
import android.media.MediaPlayer
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.net.HttpURLConnection
import java.net.URL

/** 学期手账的背景音乐：知晏、Zenn白景《当此刻听见你我》。 */
internal const val TERM_SONG_ID = 3332739305L

/** 年度手账的背景音乐：欧阳娜娜、Wing《我们终将在音乐里相遇》（纯音乐）。 */
internal const val YEAR_SONG_ID = 2107579370L
private const val MAX_VOLUME = 0.6f

/**
 * 网易云外链 302 到 CDN 上带临时签名的 mp3，只能播放时现取、不能存进 HTML。
 * CDN 给的是 http，换成 https 一样能取（App 不放行明文流量）。下架或变 VIP 时跳到 404 页，返回 null。
 */
private suspend fun resolveSongUrl(songId: Long): String? = withContext(Dispatchers.IO) {
    runCatching {
        val conn = URL("https://music.163.com/song/media/outer/url?id=$songId.mp3").openConnection() as HttpURLConnection
        conn.instanceFollowRedirects = false
        conn.connectTimeout = 8000
        conn.readTimeout = 8000
        try {
            conn.getHeaderField("Location")
                ?.takeIf { conn.responseCode in 300..399 && "music.126.net" in it && ".mp3" in it }
                ?.replaceFirst("http://", "https://")
        } finally {
            conn.disconnect()
        }
    }.getOrNull()
}

internal enum class MusicState { OFF, LOADING, PLAYING }

/** 看总结时循环放背景音乐（[songId] 网易云歌曲 id）；[playing] 为 false 或 App 退到后台时暂停，取不到直链或播放失败时回调 [onFailed]。 */
@Composable
internal fun BackgroundMusic(
    songId: Long,
    playing: Boolean,
    onStateChange: (MusicState) -> Unit,
    onFailed: () -> Unit,
) {
    val player = remember {
        MediaPlayer().apply {
            setAudioAttributes(
                AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_MEDIA)
                    .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC)
                    .build(),
            )
            isLooping = true
        }
    }
    var prepared by remember { mutableStateOf(false) }
    var loading by remember { mutableStateOf(false) }
    var foreground by remember { mutableStateOf(true) }
    val loadMutex = remember { Mutex() }

    DisposableEffect(Unit) {
        onDispose {
            runCatching { player.release() }
            onStateChange(MusicState.OFF)
        }
    }
    LaunchedEffect(playing) {
        if (!playing || prepared) return@LaunchedEffect
        loadMutex.withLock {
            if (!playing || prepared) return@withLock
            if (loading) {
                onStateChange(MusicState.LOADING)
                return@withLock
            }
            loading = true
            onStateChange(MusicState.LOADING)
            val url = try {
                resolveSongUrl(songId)
            } catch (e: CancellationException) {
                loading = false
                throw e
            }
            if (url == null) {
                loading = false
                onStateChange(MusicState.OFF)
                onFailed()
                return@withLock
            }
            val ok = runCatching {
                player.reset()
                player.setAudioAttributes(
                    AudioAttributes.Builder()
                        .setUsage(AudioAttributes.USAGE_MEDIA)
                        .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC)
                        .build(),
                )
                player.isLooping = true
                player.setOnPreparedListener {
                    loading = false
                    prepared = true
                }
                player.setOnErrorListener { _, _, _ ->
                    loading = false
                    prepared = false
                    onStateChange(MusicState.OFF)
                    onFailed()
                    true
                }
                player.setDataSource(url)
                player.prepareAsync()
            }.isSuccess
            if (!ok) {
                loading = false
                onStateChange(MusicState.OFF)
                onFailed()
            }
        }
    }
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    DisposableEffect(lifecycle) {
        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_PAUSE -> foreground = false
                Lifecycle.Event.ON_RESUME -> foreground = true
                else -> Unit
            }
        }
        lifecycle.addObserver(observer)
        onDispose { lifecycle.removeObserver(observer) }
    }
    LaunchedEffect(prepared, playing, foreground) {
        if (!prepared) {
            if (!playing) onStateChange(MusicState.OFF)
            return@LaunchedEffect
        }
        runCatching {
            if (playing && foreground) {
                onStateChange(MusicState.PLAYING)
                player.setVolume(0f, 0f)
                player.start()
                for (i in 1..20) {
                    delay(70)
                    val v = MAX_VOLUME * i / 20
                    player.setVolume(v, v)
                }
            } else {
                if (player.isPlaying) player.pause()
                if (!playing) onStateChange(MusicState.OFF)
            }
        }
    }
}
