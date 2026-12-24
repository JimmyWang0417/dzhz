package com.xjtu.toolbox.agent

import com.xjtu.toolbox.agent.bot.cast.CastCharacter

/**
 * 小岱形象的节拍：互斥的动画状态，优先级
 * LISTEN/TRANSCRIBE > STRUGGLE/DANGLE > TAP/COMET > THINKING > ALERT > WALK/PEEK > IDLE > REST。
 * LISTEN = 按住小岱说话、在听；TRANSCRIBE = 松手后语音转文字中（#557）。
 * STRUGGLE = 被拎起来拖着走；WALK = 踱步；PEEK = 扒在屏幕边上探头；
 * DANGLE = 腾空但没在挣扎（拎累了、飞在半空），平时就能悬空的角色当待命画。这四个由 [PidaiMotion] 给出。
 */
enum class PidaiBeat { REST, IDLE, ALERT, TAP, COMET, THINKING, LISTEN, TRANSCRIBE, WALK, STRUGGLE, PEEK, DANGLE }

/** 可以长时间挂着的安静姿势：入场后降到约 30 帧画，不跟着屏幕刷新率跑。 */
internal val PidaiBeat.quiet: Boolean get() = this == PidaiBeat.REST || this == PidaiBeat.PEEK || this == PidaiBeat.DANGLE

/** 一次性节拍播完后保持多久再落回去；null = 持续态，不自己结束。新角色各有各的时长。 */
fun PidaiBeat.holdMs(cast: CastCharacter?): Long? {
    if (cast != null) {
        val sec = when (this) {
            PidaiBeat.IDLE -> cast.microSec
            PidaiBeat.TAP -> cast.pokeSec
            PidaiBeat.COMET -> cast.comboSec
            else -> return null
        }
        return (sec * 1000).toLong()
    }
    return when (this) {
        // wink：bloub wink duration 1.6s
        PidaiBeat.IDLE -> 1_600L
        // poke：0.7s 收回静息脸
        PidaiBeat.TAP -> 700L
        // 连戳彩蛋（转圈转晕）：2.5s 回到静息脸
        PidaiBeat.COMET -> 2_600L
        else -> null
    }
}
