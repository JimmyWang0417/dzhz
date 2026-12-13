package com.xjtu.toolbox.termreport

import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.Typeface
import android.net.Uri
import android.os.Environment
import android.provider.MediaStore
import android.webkit.WebView
import androidx.core.graphics.applyCanvas
import androidx.core.graphics.drawable.toBitmap
import androidx.core.view.drawToBitmap
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlin.coroutines.resume

/**
 * 学期总结 / 年度总结的出图：截的就是正在显示的那个 WebView，所以导出的图和看到的一模一样。
 *
 * 每张图底部压一条淡淡的品牌条：应用图标 + 「岱宗盒子 · dzhz.top」。品牌条由原生画上去，
 * 不放在网页里——这样图标和真实的应用图标一致，网页里也不用常驻一块水印。
 */
internal object TermReportExport {

    const val SITE = "dzhz.top"

    /** 截图底部品牌条的高度（dp）。 */
    private const val BRAND_HEIGHT_DP = 64

    /** 在截图底部压品牌条（不改尺寸）：从下往上一段渐暗，图标和网址居中。 */
    fun brand(context: Context, src: Bitmap): Bitmap {
        val out = src.copy(Bitmap.Config.ARGB_8888, true)
        val d = context.resources.displayMetrics.density
        val h = BRAND_HEIGHT_DP * d
        out.applyCanvas {
            val top = height - h
            val shade = Paint().apply {
                shader = LinearGradient(0f, top, 0f, height.toFloat(), 0x00000000, 0x99000000.toInt(), Shader.TileMode.CLAMP)
            }
            drawRect(0f, top, width.toFloat(), height.toFloat(), shade)
            val text = "岱宗盒子 · $SITE"
            val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = 0xE6FFFFFF.toInt()
                textSize = 13 * d
                typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
                letterSpacing = 0.06f
            }
            val icon = 22 * d
            val gap = 8 * d
            val textW = paint.measureText(text)
            val left = (width - (icon + gap + textW)) / 2f
            val cy = height - 26 * d
            appIcon(context, icon.toInt())?.let { bmp ->
                val r = RectF(left, cy - icon / 2, left + icon, cy + icon / 2)
                drawBitmap(bmp, null, r, Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG))
            }
            drawText(text, left + icon + gap, cy - (paint.descent() + paint.ascent()) / 2, paint)
        }
        return out
    }

    /** 应用图标转成 data URI，嵌进海报二维码中间（HTML 存下来以后离线也显示）。 */
    fun logoDataUri(context: Context): String? = appIcon(context, 96)?.let { bmp ->
        val out = java.io.ByteArrayOutputStream()
        bmp.compress(Bitmap.CompressFormat.PNG, 100, out)
        "data:image/png;base64," + android.util.Base64.encodeToString(out.toByteArray(), android.util.Base64.NO_WRAP)
    }

    private fun appIcon(context: Context, size: Int): Bitmap? = runCatching {
        context.packageManager.getApplicationIcon(context.packageName).toBitmap(size, size)
    }.getOrNull()

    /** 截当前这一页（进分享模式隐藏进度条等，截完恢复），压上品牌条。 */
    suspend fun captureCurrent(context: Context, web: WebView): Bitmap {
        web.js("window.__setShareMode && window.__setShareMode(true)")
        try {
            delay(120)
            return brand(context, web.drawToBitmap())
        } finally {
            web.js("window.__setShareMode && window.__setShareMode(false)")
        }
    }

    /** 一键导出的结果：存下来的图，和没存下来的页（从 1 数）。 */
    class ExportResult(val saved: List<Uri>, val failedPages: List<Int>)

    /**
     * 逐页截图：每页先让网页把这一页定格（数字到终值、动画到结束），再截。
     * 一屏装不下的长页按屏分几张截（`__slideParts` / `__showSlidePart`），不会只截到第一屏。
     * [onProgress] 报 (已完成的页, 总页数)。
     */
    suspend fun exportAll(
        context: Context,
        web: WebView,
        album: String,
        onProgress: (Int, Int) -> Unit,
    ): ExportResult {
        val total = web.jsResult("window.__slideCount ? window.__slideCount() : 0").toIntOrNull() ?: 0
        if (total <= 0) return ExportResult(emptyList(), emptyList())
        val saved = ArrayList<Uri>(total)
        val failed = ArrayList<Int>()
        // 品牌条在网页里占多高（CSS 像素 ≈ dp）：分屏时相邻两张至少重叠这么多，交界处的字不会被品牌条盖掉
        val cover = BRAND_HEIGHT_DP + 8
        web.js("window.__setShareMode && window.__setShareMode(true)")
        try {
            for (i in 0 until total) {
                val parts = web.jsResult("window.__slideParts ? window.__slideParts($i,$cover) : 1").toIntOrNull()?.coerceIn(1, 8) ?: 1
                var pageOk = true
                for (k in 0 until parts) {
                    web.jsResult("window.__showSlidePart($i,$k,$cover)")
                    // 滚过去、重排、定格后的那一帧画出来再截
                    delay(320)
                    val shot = brand(context, web.drawToBitmap())
                    val name = if (parts == 1) "%02d.png".format(i + 1) else "%02d-%d.png".format(i + 1, k + 1)
                    val uri = save(context, shot, album, name)
                    if (uri != null) saved += uri else pageOk = false
                }
                if (!pageOk) failed += i + 1
                onProgress(i + 1, total)
            }
        } finally {
            web.js("window.__endExport && window.__endExport(); window.__setShareMode && window.__setShareMode(false)")
        }
        return ExportResult(saved, failed)
    }

    /** 存进相册「Pictures/岱宗盒子/<album>」。 */
    private suspend fun save(context: Context, bitmap: Bitmap, album: String, name: String): Uri? = withContext(Dispatchers.IO) {
        var inserted: Uri? = null
        runCatching {
            val values = ContentValues().apply {
                put(MediaStore.Images.Media.DISPLAY_NAME, "${album}_$name")
                put(MediaStore.Images.Media.MIME_TYPE, "image/png")
                put(MediaStore.Images.Media.RELATIVE_PATH, Environment.DIRECTORY_PICTURES + "/岱宗盒子/" + album)
            }
            val resolver = context.contentResolver
            val uri = resolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values) ?: error("insert failed")
            inserted = uri
            val written = resolver.openOutputStream(uri)?.use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) } ?: error("open failed")
            if (!written) error("compress failed")
            uri
        }.onFailure {
            // 记录插进去了但没写成（打不开、写到一半抛错、压缩失败）：删掉，别在相册里留空图
            inserted?.let { u -> runCatching { context.contentResolver.delete(u, null, null) } }
        }.getOrNull()
    }

    /** 一次把多张图交给系统分享。 */
    fun shareAll(context: Context, uris: List<Uri>, title: String) {
        if (uris.isEmpty()) return
        val intent = Intent(Intent.ACTION_SEND_MULTIPLE).apply {
            type = "image/png"
            putParcelableArrayListExtra(Intent.EXTRA_STREAM, ArrayList(uris))
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        context.startActivity(Intent.createChooser(intent, title).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    }

    private fun WebView.js(script: String) = evaluateJavascript(script, null)

    private suspend fun WebView.jsResult(script: String): String = suspendCancellableCoroutine { c ->
        evaluateJavascript(script) { v -> if (c.isActive) c.resume(v?.trim('"').orEmpty()) }
    }
}
