package com.xjtu.toolbox.game

import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicInteger
import javax.sound.sampled.AudioFormat
import javax.sound.sampled.AudioSystem
import javax.sound.sampled.Clip
import javax.sound.sampled.LineEvent

/**
 * 桌面音效：[Synth] 合成的样本按 [rate] 重采样、按 [volume] 缩放后交给 `javax.sound.sampled` 的 Clip。
 * 播放全在后台线程；没有声卡或设备被占用时静默跳过，隔一阵再试。
 */
private object JvmGameAudio : GameAudio {
    private const val MAX_VOICES = 6
    private const val RETRY_AFTER_MS = 30_000L

    private val format = AudioFormat(Synth.SAMPLE_RATE.toFloat(), 16, 1, true, false)
    private val samples = ConcurrentHashMap<Sfx, FloatArray>()
    private val voices = ConcurrentHashMap<Int, Voice>()
    private val nextId = AtomicInteger(1)
    private val worker = Executors.newCachedThreadPool { r -> Thread(r, "game-audio").apply { isDaemon = true } }

    @Volatile
    private var preparing = false

    @Volatile
    private var unavailableUntil = 0L

    private class Voice {
        @Volatile var clip: Clip? = null
        @Volatile var stopped = false

        fun close() {
            stopped = true
            clip?.let { c -> runCatching { c.stop(); c.close() } }
        }
    }

    @Synchronized
    override fun prepare() {
        if (preparing) return
        preparing = true
        worker.execute { Sfx.entries.forEach { sfx -> runCatching { samples[sfx] = Synth.make(sfx) } } }
    }

    override fun play(sfx: Sfx, volume: Float, rate: Float): Int {
        val source = samples[sfx] ?: run { prepare(); return 0 }
        if (System.currentTimeMillis() < unavailableUntil) return 0
        val voice = Voice()
        val id = synchronized(voices) {
            if (voices.size >= MAX_VOICES) return 0
            nextId.getAndIncrement().also { voices[it] = voice }
        }
        worker.execute { start(id, voice, source, volume.coerceIn(0f, 1f), rate.coerceIn(0.5f, 2f)) }
        return id
    }

    override fun stop(stream: Int) {
        if (stream != 0) voices.remove(stream)?.close()
    }

    private fun start(id: Int, voice: Voice, source: FloatArray, volume: Float, rate: Float) {
        try {
            val pcm = Synth.pcm16(resample(source, rate), volume)
            if (voice.stopped) return release(id)
            val clip = AudioSystem.getClip()
            voice.clip = clip
            clip.addLineListener { e -> if (e.type == LineEvent.Type.STOP) release(id) }
            clip.open(format, pcm, 0, pcm.size)
            // 打开期间被 stop 了：先关掉刚打开的这个 clip 再收尾，否则没有任何路径会释放它
            if (voice.stopped) {
                clip.close()
                return release(id)
            }
            clip.start()
        } catch (_: Throwable) {
            unavailableUntil = System.currentTimeMillis() + RETRY_AFTER_MS
            release(id)
        }
    }

    private fun release(id: Int) {
        voices.remove(id)?.close()
    }
}

actual fun gameAudio(): GameAudio = JvmGameAudio
