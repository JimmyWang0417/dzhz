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

    override val modern get() = loaded
    override val isAttached get() = loaded != null && current()
    override val supportsExport = false

    @Composable
    override fun Mount(html: String, annual: Boolean, modifier: Modifier, onLoad: () -> Unit) {
        val listener by rememberUpdatedState(onLoad)
        val parameters = remember(token, html) { js { "token"(token); "html"(html) } }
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
        if (!isAttached) return
        scope.launch {
            val applied = Host.call("reportPrivacy", token.toString(), value.toString()) == "true"
            if (isAttached) result(applied)
        }
    }

    override suspend fun shareCurrent(title: String) = error("当前仅支持本机查看")
    override suspend fun exportAll(album: String, onProgress: (Int, Int) -> Unit): ReportImageExport =
        error("当前仅支持本机查看")

    companion object {
        private val mounted = mutableMapOf<Int, HarmonyReportViewer>()

        fun receive(id: Int, event: Int, message: String) {
            val viewer = mounted[id]?.takeIf { it.current() } ?: return
            if (event == 40) {
                viewer.loaded = message == "true"
                viewer.onLoad?.invoke()
            } else {
                viewer.loaded = null
                Host.notify("无法显示本机报告")
            }
        }
    }
}
