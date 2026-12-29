package com.xjtu.toolbox.sports

import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.view.View
import android.webkit.WebView
import com.xjtu.toolbox.browser.GestureLockedWebView
import com.xjtu.toolbox.platform.showBriefMessage
import com.xjtu.toolbox.app.l10n.AppStrings

internal fun bindRunSession(current: () -> Boolean): (WebView) -> (() -> Unit) = { view ->
    val session = RunSession(view as GestureLockedWebView, current)
    session.start()
    session::close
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

    fun start() {
        web.pageChanged = { url ->
            if (!isRunPage(url)) {
                stop()
                notice.poll(onRunPage = false, visible = false)
            }
        }
        handler.post(this)
    }

    fun close() {
        closed = true
        web.pageChanged = null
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
            showBriefMessage(AppStrings.current.sportsRunBgInterrupted)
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
                showBriefMessage(AppStrings.current.sportsRunBgStarted)
            } else {
                stop()
                if (visible() && current()) showBriefMessage(AppStrings.current.sportsRunBgStopped)
            }
        }
        // Missing permissions may synchronously decline before start returns.
        if (generation == owner && !closed) release = cancel else cancel()
    }
}
