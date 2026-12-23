package com.xjtu.toolbox.sports

import com.xjtu.toolbox.fitness.FitnessProtocol
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.view.View
import android.webkit.WebView
import com.xjtu.toolbox.browser.GestureLockedWebView
import com.xjtu.toolbox.platform.showBriefMessage

// Read only two scalar fields. Never pass a location, URL, page text or account to native code.
private val runPath = FitnessProtocol.H5_HOME_URL.removePrefix(SPORTS_RUN_WEB_ORIGIN).substringBefore("#")

internal fun isRunPage(url: String): Boolean = isSportsRunWebOrigin(url) &&
    android.net.Uri.parse(url).encodedPath == runPath &&
    url.substringAfter('#', "").substringBefore('?') == "/pages/run/runing"

private val readRunState = """
    (() => {
      try {
        if (location.origin !== "$SPORTS_RUN_WEB_ORIGIN" ||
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

internal fun parseRunObservation(raw: String?): Pair<Boolean, Long>? {
    if (raw == null || raw.length > 32) return null
    val match = observation.matchEntire(raw) ?: return null
    val elapsed = match.groupValues[2].toLongOrNull() ?: return null
    return (match.groupValues[1] == "true") to elapsed
}

internal fun bindRunSession(current: () -> Boolean): (WebView) -> (() -> Unit) = { view ->
    val session = RunSession(view as GestureLockedWebView, current)
    session.start()
    session::close
}

/** Keep a single reminder only while the same run page remains open. */
internal class RunInterruptionNotice {
    private var pending = false

    fun stopped() { pending = true }

    fun poll(onRunPage: Boolean, visible: Boolean): Boolean {
        if (!onRunPage) pending = false
        if (!pending || !visible) return false
        pending = false
        return true
    }
}

/** A route match permits observation, never starts a service. */
private class RunSession(
    private val web: GestureLockedWebView,
    private val current: () -> Boolean,
) : Runnable {
    private val handler = Handler(Looper.getMainLooper())
    private val detector = RunStartDetector()
    private val notice = RunInterruptionNotice()
    private var closed = false
    private var generation = 0L
    private var release: (() -> Unit)? = null
    private var waiting = false
    private var since = 0L

    fun start() { handler.post(this) }

    fun close() {
        closed = true
        handler.removeCallbacks(this)
        stop()
    }

    private fun stop() {
        generation++
        waiting = false
        detector.reset()
        val cancel = release
        if (cancel != null && !closed && !visible() && eligible()) notice.stopped()
        release = null
        try { cancel?.invoke() } finally { web.holdForRun(false) }
    }

    private fun visible() = web.windowVisibility == View.VISIBLE && web.hasWindowFocus()
    private fun eligible(): Boolean {
        val url = web.url ?: return false
        return current() && web.isAttachedToWindow && isRunPage(url)
    }

    override fun run() {
        if (closed) return
        if (!current()) { web.disposeBinding(); return }
        handler.postDelayed(this, 1000)
        val onRunPage = eligible()
        val foreground = visible()
        if (notice.poll(onRunPage, foreground)) {
            showBriefMessage("后台定位已中断，请核对学校页面中的轨迹和里程")
        }
        if (!onRunPage || (release == null && !foreground)) {
            stop()
            return
        }
        if (waiting) {
            if (SystemClock.elapsedRealtime() - since >= 3000) stop()
            return
        }
        val owner = generation
        since = SystemClock.elapsedRealtime()
        waiting = true
        try {
            web.evaluateJavascript(readRunState) { raw ->
                if (closed || owner != generation) return@evaluateJavascript
                waiting = false
                val now = SystemClock.elapsedRealtime()
                val state = parseRunObservation(raw)
                if (state == null || now - since >= 3000 || !eligible()) {
                    stop()
                } else if (detector.observe(now, visible(), state.first, state.second)) {
                    if (release == null) acquire()
                } else if (release != null) stop()
            }
        } catch (_: RuntimeException) { stop() }
    }

    private fun acquire() {
        if (!visible() || !eligible()) { stop(); return }
        val owner = generation
        val cancel = RunLease.start(web.context) { active ->
            if (owner != generation || closed) return@start
            if (active && visible() && eligible()) {
                web.holdForRun(true)
                showBriefMessage("后台定位已开启，可以锁屏或切换应用")
            } else {
                stop()
                if (visible() && current()) showBriefMessage("后台定位未开启或已停止，锁屏或切换应用可能中断记录")
            }
        }
        // Missing permissions may synchronously decline before start returns.
        if (generation == owner && !closed) release = cancel else cancel()
    }
}
