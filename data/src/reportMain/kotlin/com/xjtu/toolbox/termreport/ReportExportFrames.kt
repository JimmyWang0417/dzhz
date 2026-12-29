package com.xjtu.toolbox.termreport

import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive

/** Only the local report renderer implements these commands. No script or URL comes from a route. */
interface ReportFrameSurface {
    suspend fun pageCount(): Int
    suspend fun start()
    suspend fun parts(page: Int, overlap: Int): Int
    suspend fun show(page: Int, part: Int, overlap: Int): Boolean
    /** Enqueue restoration even when the export coroutine has been cancelled. */
    fun finish(all: Boolean)
}

object ReportExportFrames {
    const val BRAND_HEIGHT_DP = 64
    const val BRAND_LABEL = "岱宗盒子 · dzhz.top" // l10n-ignore — 导出水印

    /** Renderers without a native bitmap canvas can put the same footer inside their local document. */
    fun brandedDocument(html: String): String = html.replaceFirst("</head>", """
        <style>
        body.sharing::after{content:"$BRAND_LABEL";pointer-events:none;position:fixed;inset:auto 0 0;
        height:${BRAND_HEIGHT_DP}px;z-index:2147483647;box-sizing:border-box;padding:12px 0 0 30px;
        display:flex;align-items:center;justify-content:center;font:bold 13px sans-serif;letter-spacing:.06em;
        color:rgba(255,255,255,.9);background:linear-gradient(transparent,rgba(0,0,0,.6))}
        body.sharing::before{content:"";position:fixed;bottom:15px;left:calc(50% - 80px);z-index:2147483647;
        width:22px;height:22px;pointer-events:none;background:var(--report-app-icon) center/contain no-repeat}
        </style></head>""".trimIndent())

    private const val OVERLAP = BRAND_HEIGHT_DP + 8

    suspend fun <T> current(surface: ReportFrameSurface, capture: suspend () -> T): T {
        try {
            surface.start()
            delay(120)
            return capture()
        } finally {
            surface.finish(false)
        }
    }

    suspend fun all(
        surface: ReportFrameSurface,
        onProgress: (Int, Int) -> Unit,
        capture: suspend (page: Int, name: String) -> Boolean,
    ): List<Int> {
        val total = surface.pageCount()
        if (total <= 0) return emptyList()
        val failed = mutableListOf<Int>()
        try {
            surface.start()
            repeat(total) { page ->
                currentCoroutineContext().ensureActive()
                val parts = surface.parts(page, OVERLAP).coerceIn(1, 8)
                var ok = true
                repeat(parts) { part ->
                    if (!surface.show(page, part, OVERLAP)) {
                        ok = false
                    } else {
                        delay(320)
                        val number = (page + 1).toString().padStart(2, '0')
                        val name = if (parts == 1) "$number.png" else "$number-${part + 1}.png"
                        if (!capture(page + 1, name)) ok = false
                    }
                }
                if (!ok) failed += page + 1
                onProgress(page + 1, total)
            }
        } finally {
            surface.finish(true)
        }
        return failed
    }
}
