package com.xjtu.toolbox.harmony

import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.interop.ArkUIView
import androidx.compose.ui.napi.js
import com.xjtu.toolbox.termreport.ReportImageExport
import com.xjtu.toolbox.termreport.ReportViewerSurface
import com.xjtu.toolbox.termreport.ReportExportFrames
import com.xjtu.toolbox.termreport.ReportFrameSurface
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.serialization.encodeToString
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch

/** Only the shared page can mount a report. Its private document is passed directly to the content view. */
internal class HarmonyReportViewer(
    private val scope: CoroutineScope,
    private val current: () -> Boolean,
) : ReportViewerSurface {
    private val token = Host.newSignalId()
    private var loaded by mutableStateOf<Boolean?>(null)
    private var onLoad: (() -> Unit)? = null
    private var onGone: (() -> Unit)? = null

    override fun setRendererGoneListener(listener: (() -> Unit)?) {
        onGone = listener
    }

    override val modern get() = loaded
    override val isAttached get() = loaded != null && current()
    private var masked = false

    @Composable
    override fun Mount(html: String, annual: Boolean, modifier: Modifier, onLoad: () -> Unit) {
        val listener by rememberUpdatedState(onLoad)
        val parameters = remember(token, html) { js { "token"(token); "html"(ReportExportFrames.brandedDocument(html)) } }
        DisposableEffect(token) {
            mounted[token] = this@HarmonyReportViewer
            this@HarmonyReportViewer.onLoad = { listener() }
            onDispose {
                mounted.remove(token)
                loaded = null
                this@HarmonyReportViewer.onLoad = null
            }
        }
        key(token) {
            ArkUIView(
                name = "DzhzReportSurface", modifier = modifier, parameter = parameters,
                background = Color.Transparent, interactive = true, stopPropagation = true,
            )
        }
    }

    override fun openContents() {
        if (isAttached) Host.post("reportToc", token.toString())
    }

    override fun setPrivate(value: Boolean, result: (Boolean) -> Unit) {
        if (!isAttached) return result(false)
        scope.launch {
            val applied = try {
                command("reportPrivacy", value.toString()) == "true"
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                false
            }
            if (applied) masked = value
            result(applied)
        }
    }

    private suspend fun command(op: String, body: String = ""): String {
        currentCoroutineContext().ensureActive()
        if (!isAttached) throw CancellationException()
        val reply = Host.call(op, token.toString(), body, enqueueWith = { start -> if (isAttached) start() })
        currentCoroutineContext().ensureActive()
        if (!isAttached) throw CancellationException()
        return reply
    }

    private val frames = object : ReportFrameSurface {
        override suspend fun pageCount() = command("reportFrame", "count").toInt()
        override suspend fun start() {
            check(command("reportFrame", "begin:$masked") == "true")
        }
        override suspend fun parts(page: Int, overlap: Int) =
            command("reportFrame", "parts:$page:$overlap").toInt()
        override suspend fun show(page: Int, part: Int, overlap: Int) =
            command("reportFrame", "show:$page:$part:$overlap") == "true"
        override fun finish(all: Boolean) {
            Host.post("reportFrame", token.toString(), if (all) "restore" else "end")
        }
    }

    private fun release() = Host.post("reportRelease", token.toString())

    override suspend fun shareCurrent(title: String) {
        try {
            ReportExportFrames.current(frames) { check(command("reportCapture", masked.toString()) == "true") }
            check(command("reportShareOne", title) == "ok")
        } finally {
            release()
        }
    }

    override suspend fun exportAll(album: String, onProgress: (Int, Int) -> Unit): ReportImageExport {
        val pages = mutableListOf<Int>()
        val names = mutableListOf<String>()
        var retained = false
        try {
            val failures = ReportExportFrames.all(frames, onProgress) { page, name ->
                val captured = command("reportCapture", masked.toString()) == "true"
                if (captured) {
                    pages += page
                    names += "${album}_$name"
                }
                captured
            }.toMutableSet()
            val saved = if (names.isEmpty()) "" else command("reportSave",
                kotlinx.serialization.json.Json.encodeToString(names))
            if (names.isNotEmpty() && saved.isEmpty()) throw CancellationException()
            check(saved.length == pages.size && saved.all { it == '0' || it == '1' })
            pages.forEachIndexed { i, page -> if (saved[i] == '0') failures += page }
            retained = '1' in saved
            return ReportImageExport(saved.count { it == '1' }, failures.sorted(), namedAlbum = false) { title ->
                try {
                    check(command("reportShareSaved", title) == "ok")
                } finally {
                    release()
                }
            }
        } finally {
            if (!retained) release()
        }
    }

    companion object {
        private val mounted = mutableMapOf<Int, HarmonyReportViewer>()

        fun receive(id: Int, event: Int, message: String) {
            val viewer = mounted[id]?.takeIf { it.current() } ?: return
            if (event == 40) {
                viewer.loaded = message == "true"
                viewer.onLoad?.invoke()
            } else {
                viewer.loaded = null
                val close = viewer.onGone
                viewer.onGone = null
                if (close != null) close() else Host.notify("无法显示本机报告")
            }
        }
    }
}
