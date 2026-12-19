package com.xjtu.toolbox.sports

/**
 * #1065 的 debug 实验。每个账号、网页实例各持有一个，按采样顺序在同一线程调用。
 * nowMs 用单调时钟。学校计时单位尚未确认，只比较大小，不推算秒数或里程。
 * 路由不证明开跑。调用方须校验来源与字段类型，异常、离页、撤权和无回调超时均调用
 * [reset] 并停止保持。这里仅能在收到下一次采样时发现间隔过长。
 */
internal class RunStartDetector {
    private enum class State { WAITING, IDLE, STARTING, ACTIVE }

    private var state = State.WAITING
    private var lastAt = -1L
    private var lastProgressAt = -1L
    private var lastElapsed = 0L

    fun reset() {
        state = State.WAITING
        lastProgressAt = -1L
        lastElapsed = 0L
        // 保留单调时间上界，过期回调不能重新制造待跑边沿。
    }

    fun observe(nowMs: Long, foreground: Boolean, started: Boolean, elapsed: Long): Boolean {
        if (nowMs <= lastAt) {
            reset()
            return false
        }
        if (lastAt >= 0 && nowMs - lastAt > MAX_GAP_MS) reset()
        lastAt = nowMs

        if (!started) {
            reset()
            if (foreground && elapsed == 0L) state = State.IDLE
            return false
        }
        if (state == State.WAITING || (!foreground && state != State.ACTIVE) || elapsed < 0L) {
            reset()
            return false
        }

        // isStart 变真时可能还在倒计时。只在前台看到两个连续递增的正值后放行。
        // 网页定时器和采样不同步，连续读到同一秒不代表暂停。重复值不能续期或触发启动。
        if (elapsed < lastElapsed || (lastProgressAt >= 0 && nowMs - lastProgressAt > MAX_GAP_MS)) {
            reset()
            return false
        }
        if (elapsed == lastElapsed) return state == State.ACTIVE
        lastProgressAt = nowMs
        state = if (lastElapsed > 0L) State.ACTIVE else State.STARTING
        lastElapsed = elapsed
        return state == State.ACTIVE
    }

    private companion object {
        const val MAX_GAP_MS = 3_000L
    }
}
