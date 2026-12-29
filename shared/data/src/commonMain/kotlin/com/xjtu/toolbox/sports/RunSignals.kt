package com.xjtu.toolbox.sports

import com.xjtu.toolbox.shared.data.l10n.SharedDataStrings
import com.xjtu.toolbox.fitness.FitnessWire
import com.xjtu.toolbox.fitness.SportsRunWeb

const val RUN_LEASE_LIMIT_MS = 3 * 60 * 60 * 1000L
val RUN_INTERRUPTED: String get() = SharedDataStrings.current.sportsRunInterrupted
val RUN_BACKGROUND_ACTIVE: String get() = SharedDataStrings.current.sportsRunBackgroundActive
val RUN_BACKGROUND_UNAVAILABLE: String get() = SharedDataStrings.current.sportsRunBackgroundUnavailable

// 仅读取两个标量字段；绝不把位置、URL、页面正文或账号传给原生代码。
private val runPath = FitnessWire.H5_HOME_URL.removePrefix(SportsRunWeb.ORIGIN).substringBefore("#")

fun isRunPage(url: String?): Boolean {
    if (url == null || !SportsRunWeb.isRunningRoute(url)) return false
    val page = url.substringBefore('#').substringBefore('?')
    return page == SportsRunWeb.ORIGIN + runPath || page == "${SportsRunWeb.ORIGIN}:443$runPath"
}

val readRunState = """
    (() => {
      try {
        if (location.origin !== "${SportsRunWeb.ORIGIN}" ||
            location.pathname !== "$runPath" ||
            location.hash.split('?')[0] !== '#/pages/run/runing') return null;
        const pages = getCurrentPages(), vm = pages[pages.length - 1].${'$'}vm;
        const started = vm.isStart, elapsed = vm.runTime;
        if (typeof started !== 'boolean' || !Number.isSafeInteger(elapsed) || elapsed < 0) return null;
        return [started, elapsed];
      } catch (_) { return null; }
    })()
""".trimIndent()

private val observation = Regex("""\[(true|false),(0|[1-9][0-9]*)\]""")

fun parseRunObservation(raw: String?): Pair<Boolean, Long>? {
    if (raw == null || raw.length > 32) return null
    val match = observation.matchEntire(raw) ?: return null
    val elapsed = match.groupValues[2].toLongOrNull() ?: return null
    if (elapsed > 9_007_199_254_740_991L) return null // Number.MAX_SAFE_INTEGER
    return (match.groupValues[1] == "true") to elapsed
}

/** 仅在同一跑步页面仍打开时保留单次中断提醒。 */
class RunInterruptionNotice {
    private var pending = false

    fun stopped() { pending = true }

    fun poll(onRunPage: Boolean, visible: Boolean): Boolean {
        if (!onRunPage) pending = false
        if (!pending || !visible) return false
        pending = false
        return true
    }
}

/**
 * 每个账号、网页实例各持有一个，按采样顺序在同一线程调用。
 * nowMs 用单调时钟。学校计时单位尚未确认，只比较大小，不推算秒数或里程。
 * 路由不证明开跑。调用方须校验来源与字段类型，异常、离页、撤权和无回调超时均调用
 * [reset] 并停止保持。这里仅能在收到下一次采样时发现间隔过长。
 */
class RunStartDetector {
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
        if (nowMs <= lastAt) { reset(); return false }
        if (lastAt >= 0 && nowMs - lastAt > MAX_GAP_MS) reset()
        lastAt = nowMs
        if (!started) return onNotStarted(foreground, elapsed)
        return onStarted(nowMs, foreground, elapsed)
    }

    private fun onNotStarted(foreground: Boolean, elapsed: Long): Boolean {
        reset()
        if (foreground && elapsed == 0L) state = State.IDLE
        return false
    }

    private fun onStarted(nowMs: Long, foreground: Boolean, elapsed: Long): Boolean {
        val invalidContext = state == State.WAITING || (!foreground && state != State.ACTIVE) || elapsed < 0L
        val staleProgress = elapsed < lastElapsed || (lastProgressAt >= 0 && nowMs - lastProgressAt > MAX_GAP_MS)
        if (invalidContext || staleProgress) { reset(); return false }
        // 网页定时器与采样不同步，连续读到同一秒不算暂停，但也不能续期或触发启动。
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

/** 正在进行或已暂停未结束的跑步在退出时都需要显式确认。 */
fun sportsRunBackConfirmationScript(): String = """
    (function(){
      try{
        var p=getCurrentPages(),v=p[p.length-1].${'$'}vm;
        return v.isStart !== false || v.runTime !== 0;
      }catch(e){return true;}
    })();
""".trimIndent()
