package com.xjtu.toolbox.game

/** iOS：骨架阶段不出声。TODO 用 AVAudioEngine / AVAudioPlayer 播放音效资源。 */
private object SilentIosGameAudio : GameAudio {
    override fun prepare() {}
    override fun play(sfx: Sfx, volume: Float, rate: Float): Int = 0
    override fun stop(stream: Int) {}
}

actual fun gameAudio(): GameAudio = SilentIosGameAudio
