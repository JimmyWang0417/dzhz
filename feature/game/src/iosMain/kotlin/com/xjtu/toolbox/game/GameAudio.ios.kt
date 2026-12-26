@file:OptIn(ExperimentalForeignApi::class, BetaInteropApi::class)

package com.xjtu.toolbox.game

import kotlin.math.abs
import kotlinx.cinterop.BetaInteropApi
import kotlinx.cinterop.ExperimentalForeignApi
import kotlinx.cinterop.addressOf
import kotlinx.cinterop.convert
import kotlinx.cinterop.usePinned
import platform.AVFAudio.AVAudioPlayer
import platform.AVFAudio.AVAudioSession
import platform.AVFAudio.AVAudioSessionCategoryAmbient
import platform.Foundation.NSData
import platform.Foundation.NSRecursiveLock
import platform.Foundation.create
import platform.darwin.dispatch_async
import platform.darwin.dispatch_queue_create

/**
 * iOS 音效：[Synth] 合成的样本先按倍率重采样，再交给 AVAudioPlayer 播内存里的 WAV。
 * AVAudioPlayer 自带的 rate 只变快慢不变调，所以不用它。
 * 会话用 ambient：尊重静音键，也不打断用户正在听的音乐。
 */
private object IosGameAudio : GameAudio {
    private const val MAX_VOICES = 6

    /** 合成、建播放器都在这条串行队列上，不占主线程。 */
    private val queue = dispatch_queue_create("com.xjtu.toolbox.game-audio", null)
    private val lock = NSRecursiveLock()
    private val samples = HashMap<Sfx, FloatArray>()
    private val voices = LinkedHashMap<Int, Voice>()
    private var preparing = false
    private var nextId = 0

    private class Voice {
        var player: AVAudioPlayer? = null
        val finished: Boolean get() = player?.playing == false
    }

    private inline fun <T> locked(block: () -> T): T {
        lock.lock()
        try {
            return block()
        } finally {
            lock.unlock()
        }
    }

    override fun prepare() {
        val first = locked { !preparing.also { preparing = true } }
        if (!first) return
        dispatch_async(queue) {
            Sfx.entries.forEach { sfx ->
                val made = Synth.make(sfx)
                locked { samples[sfx] = made }
            }
        }
    }

    override fun play(sfx: Sfx, volume: Float, rate: Float): Int {
        if (!volume.isFinite() || !rate.isFinite()) return 0
        val source = locked { samples[sfx] }
        if (source == null) {
            prepare()
            return 0
        }
        val voice = Voice()
        val id = locked {
            voices.entries.filter { it.value.finished }.map { it.key }.forEach { voices.remove(it) }
            if (voices.size >= MAX_VOICES) 0 else (++nextId).also { voices[it] = voice }
        }
        if (id == 0) return 0
        dispatch_async(queue) { start(id, voice, source, volume.coerceIn(0f, 1f), rate.coerceIn(0.5f, 2f)) }
        return id
    }

    override fun stop(stream: Int) {
        if (stream == 0) return
        val player = locked { voices.remove(stream)?.player }
        if (player != null) dispatch_async(queue) { player.stop() }
    }

    private fun start(id: Int, voice: Voice, source: FloatArray, volume: Float, rate: Float) {
        val started = runCatching {
            val session = AVAudioSession.sharedInstance()
            // 播视频会把它改成 playback，回来玩游戏时改回去
            if (session.category != AVAudioSessionCategoryAmbient) session.setCategory(AVAudioSessionCategoryAmbient, error = null)
            val player = AVAudioPlayer(data = Synth.wav(resample(source, rate)).toNSData(), error = null)
            player.volume = volume
            player.prepareToPlay()
            // 还没播就被停掉的，不再出声
            val wanted = locked { (voices[id] === voice).also { if (it) voice.player = player } }
            wanted && player.play()
        }.getOrDefault(false)
        if (!started) locked { voices.remove(id) }
    }
}

private fun ByteArray.toNSData(): NSData = usePinned { NSData.create(bytes = it.addressOf(0), length = size.convert()) }

/** 线性插值变调：[rate] > 1 变快变高，与桌面同一个算法。 */
private fun resample(x: FloatArray, rate: Float): FloatArray {
    if (x.isEmpty() || abs(rate - 1f) < 0.01f) return x
    return FloatArray((x.size / rate).toInt()) { i ->
        val p = i * rate
        val k = p.toInt()
        val a = x[k.coerceAtMost(x.lastIndex)]
        val b = x[(k + 1).coerceAtMost(x.lastIndex)]
        a + (b - a) * (p - k)
    }
}

actual fun gameAudio(): GameAudio = IosGameAudio
