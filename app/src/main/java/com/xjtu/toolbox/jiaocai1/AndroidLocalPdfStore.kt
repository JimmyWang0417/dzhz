package com.xjtu.toolbox.jiaocai1

import com.xjtu.toolbox.util.toHex
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.pdf.PdfRenderer
import android.net.Uri
import android.os.ParcelFileDescriptor
import android.provider.OpenableColumns
import com.xjtu.toolbox.platform.Log
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream
import java.io.File
import java.security.MessageDigest
import kotlin.math.sqrt

private const val TAG = "AndroidLocalPdf"
private const val RENDER_MAX_WIDTH = 1440
private const val THUMB_MAX_WIDTH = 400
/** 单页位图的像素上限（ARGB_8888 约 32 MB），超长页面按比例缩小。 */
private const val RENDER_MAX_PIXELS = 8_000_000f
private const val JPEG_QUALITY = 88
private const val IMPORT_MAX_BYTES = 512L * 1024 * 1024

private fun localPdfDirectory(context: Context): File = File(context.filesDir, "local_pdfs")

internal fun readLocalTextbookPage(context: Context, ssno: String, index: Int): String? {
    if (android.os.Build.VERSION.SDK_INT < 35 || !isLocalPdfSsno(ssno)) return null
    val id = ssno.removePrefix(LOCAL_PDF_PREFIX)
    if (!id.matches(Regex("[a-f0-9]{16}"))) return null
    val file = File(localPdfDirectory(context), "$id.pdf")
    return runCatching {
        val descriptor = ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY)
        val renderer = try {
            PdfRenderer(descriptor)
        } catch (failure: Exception) {
            descriptor.close()
            throw failure
        }
        renderer.use { pdf ->
            if (index !in 0 until pdf.pageCount) return@use null
            pdf.openPage(index).use { page ->
                buildString {
                    for (block in page.textContents) {
                        val remaining = TextbookPluginBridge.MAX_PAGE_TEXT - length
                        if (remaining <= 1) break
                        if (isNotEmpty()) append('\n')
                        append(block.text.take(remaining - 1))
                    }
                }.trim()
            }
        }
    }.getOrNull()
}

/**
 * Android 端本地 PDF 书架存储与页图渲染（#548）。
 *
 * - 原文件持久化在 `filesDir/local_pdfs/<id>.pdf`（不放 `cacheDir`，避免系统清理缓存丢书）
 * - 渲染后的页面 JPEG 缓存在 `cacheDir/jiaocai1/local_<id>/p_<index>_w<宽度>.jpg`，缩略图与阅读页各存各的
 * - 使用系统原生 [PdfRenderer]，零额外依赖，[Mutex] 保证并发翻页/预取线程安全
 */
class AndroidLocalPdfStore(context: Context) : LocalPdfBookStore {

    private val appContext = context.applicationContext
    private val renderMutex = Mutex()
    private val prefetchScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val prefetchJobs = mutableMapOf<Int, Job>()

    private fun pdfDir(): File = localPdfDirectory(appContext).apply { mkdirs() }

    private fun pdfFile(ssno: String): File {
        val id = ssno.removePrefix(LOCAL_PDF_PREFIX).replace(Regex("[^a-zA-Z0-9_-]"), "_")
        return File(pdfDir(), "$id.pdf")
    }

    private fun pageCacheDir(ssno: String): File {
        val id = ssno.removePrefix(LOCAL_PDF_PREFIX).replace(Regex("[^a-zA-Z0-9_-]"), "_")
        return File(File(appContext.cacheDir, "jiaocai1"), "local_$id").apply { mkdirs() }
    }

    private fun pageCacheFile(ssno: String, index: Int, maxWidth: Int): File =
        File(pageCacheDir(ssno), "p_${index}_w$maxWidth.jpg")

    /** 写完整才改名落位：写到一半失败不会留下一张坏图被后续读取命中。 */
    private fun publishPage(target: File, bytes: ByteArray) {
        val tmp = File.createTempFile("page-", ".tmp", target.parentFile)
        try {
            tmp.writeBytes(bytes)
            check(tmp.renameTo(target)) { "页缓存改名失败" }
        } finally {
            tmp.delete()
        }
    }

    override suspend fun openBook(ssno: String): Jiaocai1BookHandle? = withContext(Dispatchers.IO) {
        val file = pdfFile(ssno)
        if (!file.exists()) return@withContext null
        val pageCount = renderMutex.withLock {
            runCatching {
                ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY).use { fd ->
                    PdfRenderer(fd).use { it.pageCount }
                }
            }.onFailure { Log.w(TAG, "打开本地 PDF 失败：${it.message}") }.getOrNull()
        } ?: return@withContext null
        if (pageCount <= 0) return@withContext null
        // 8 种页型里只填第 5 类（正文 1..pageCount），其余留空范围（1..0）
        val ranges = List(Jiaocai1Paging.TYPE_COUNT) { type ->
            if (type == Jiaocai1Paging.TYPE_CONTENT) 1..pageCount else 1..0
        }
        Jiaocai1BookHandle(
            ssno = ssno,
            title = "",
            jpgPath = "",
            pageRanges = ranges,
            bookPages = pageCount,
        )
    }

    override suspend fun pageBytes(handle: Jiaocai1BookHandle, page: Jiaocai1Page): ByteArray? =
        renderPage(handle.ssno, page.index, RENDER_MAX_WIDTH)

    override suspend fun coverBytes(url: String): ByteArray? = null

    override suspend fun cachedFirstPageBytes(ssno: String): ByteArray? = withContext(Dispatchers.IO) {
        val first = pageCacheFile(ssno, 0, RENDER_MAX_WIDTH)
        if (first.exists()) return@withContext runCatching { first.readBytes() }.getOrNull()
        if (!pdfFile(ssno).exists()) return@withContext null
        renderPage(ssno, 0, THUMB_MAX_WIDTH)
    }

    override fun prefetchWindow(handle: Jiaocai1BookHandle, center: Int) {
        val pages = handle.pages
        val keep = (center - 2..center + 2).filter { it in pages.indices }.toSet()
        prefetchJobs.entries.removeAll { (idx, job) ->
            if (idx in keep || (idx == 0 && job.isActive)) false else {
                job.cancel()
                true
            }
        }
        for (idx in keep) {
            if (prefetchJobs[idx]?.isActive == true) continue
            prefetchJobs[idx] = prefetchScope.launch {
                renderPage(handle.ssno, idx, RENDER_MAX_WIDTH)
            }
        }
    }

    override suspend fun evictBook(ssno: String) {
        withContext(Dispatchers.IO) {
            renderMutex.withLock { runCatching { pageCacheDir(ssno).deleteRecursively() } }
        }
    }

    override suspend fun removeBook(ssno: String, deleteRow: suspend () -> Unit): Boolean {
        // 删文件和删行在同一把锁里做完，不会被导入插在中间，也不会因离开页面只做一半
        val gone = withContext(Dispatchers.IO + NonCancellable) {
            originals.withLock {
                pdfFile(ssno).let { !it.exists() || it.delete() }.also { if (it) deleteRow() }
            }
        }
        if (gone) evictBook(ssno)
        return gone
    }

    override fun closePages() {
        prefetchJobs.values.forEach { it.cancel() }
        prefetchJobs.clear()
        prefetchScope.cancel()
    }

    private suspend fun renderPage(ssno: String, index: Int, maxWidth: Int): ByteArray? =
        withContext(Dispatchers.IO) {
            val cached = pageCacheFile(ssno, index, maxWidth)
            if (cached.exists()) {
                return@withContext runCatching { cached.readBytes() }.getOrNull()
            }
            val file = pdfFile(ssno)
            if (!file.exists()) return@withContext null
            renderMutex.withLock {
                if (cached.exists()) {
                    return@withLock runCatching { cached.readBytes() }.getOrNull()
                }
                runCatching {
                    ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY).use { fd ->
                        PdfRenderer(fd).use { renderer ->
                            if (index !in 0 until renderer.pageCount) return@runCatching null
                            renderer.openPage(index).use { page ->
                                val pageWidth = page.width.coerceAtLeast(1).toFloat()
                                val pageHeight = page.height.coerceAtLeast(1).toFloat()
                                val scale = minOf(maxWidth / pageWidth, sqrt(RENDER_MAX_PIXELS / (pageWidth * pageHeight)))
                                val w = (page.width * scale).toInt().coerceIn(1, maxWidth)
                                val h = (page.height * scale).toInt().coerceAtLeast(1)
                                val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
                                try {
                                    // 许多 PDF 页面底色透明，先铺白底避免深色文字无法阅读
                                    Canvas(bmp).drawColor(Color.WHITE)
                                    page.render(bmp, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
                                    val out = ByteArrayOutputStream()
                                    bmp.compress(Bitmap.CompressFormat.JPEG, JPEG_QUALITY, out)
                                    val bytes = out.toByteArray()
                                    runCatching { publishPage(cached, bytes) }
                                        .onFailure { Log.w(TAG, "写页缓存失败：${it.message}") }
                                    bytes
                                } finally {
                                    bmp.recycle()
                                }
                            }
                        }
                    }
                }.onFailure { Log.w(TAG, "渲染本地 PDF 第 ${index + 1} 页失败：${it.message}") }.getOrNull()
            }
        }

    companion object {
        /** 原件的落盘与删除串行：导入和移出各有自己的实例，不能同时动同一本。 */
        private val originals = Mutex()

        /** 从系统文件选择器返回的 [uri] 导入 PDF 到书架；同内容文件去重，保留已有进度。 */
        suspend fun importFromUri(
            context: Context,
            uri: Uri,
            shelfStore: Jiaocai1ShelfStore,
        ): Jiaocai1ShelfRecord = withContext(Dispatchers.IO) {
            val app = context.applicationContext
            val dir = localPdfDirectory(app).apply { mkdirs() }
            val tmp = File.createTempFile("import-", ".pdf", dir)
            val digest = MessageDigest.getInstance("SHA-256")
            try {
                val resolver = app.contentResolver
                val input = resolver.openInputStream(uri) ?: error("无法读取所选文件")
                input.use { src ->
                    tmp.outputStream().use { dst ->
                        val buf = ByteArray(16 * 1024)
                        var total = 0L
                        while (true) {
                            val n = src.read(buf)
                            if (n <= 0) break
                            total += n
                            if (total > IMPORT_MAX_BYTES) error("PDF 超过 512 MB，无法导入")
                            dst.write(buf, 0, n)
                            digest.update(buf, 0, n)
                        }
                    }
                }
                val pageCount = runCatching {
                    ParcelFileDescriptor.open(tmp, ParcelFileDescriptor.MODE_READ_ONLY).use { fd ->
                        PdfRenderer(fd).use { it.pageCount }
                    }
                }.getOrElse { error("PDF 无法打开（可能已损坏或受密码保护）") }
                if (pageCount <= 0) error("PDF 没有可读页面")

                val hash = digest.digest().copyOf(8).toHex()
                val ssno = "$LOCAL_PDF_PREFIX$hash"
                val dest = File(dir, "$hash.pdf")
                val displayTitle = queryDisplayName(app, uri)
                    ?.removeSuffix(".pdf")
                    ?.removeSuffix(".PDF")
                    ?.trim()
                    ?.takeIf { it.isNotBlank() }
                    ?: "本地 PDF"

                // 落盘和上架不可取消：要么都成，要么都没有
                withContext(NonCancellable) { originals.withLock {
                    val created = !dest.exists()
                    // 同目录改名是原子的；不退回逐字节复制，免得中断后留下半本书被当成已导入
                    if (created && !tmp.renameTo(dest)) error("保存 PDF 失败")
                    try {
                        val now = System.currentTimeMillis()
                        val existing = shelfStore.get(ssno)
                        val record = existing?.copy(
                            totalPages = pageCount,
                            lastReadIndex = existing.lastReadIndex.coerceIn(0, pageCount - 1),
                            lastReadAt = now,
                        ) ?: Jiaocai1ShelfRecord(
                            ssno = ssno,
                            title = displayTitle,
                            author = "本地 PDF",
                            coverUrl = "",
                            totalPages = pageCount,
                            lastReadIndex = 0,
                            lastReadAt = now,
                            addedAt = now,
                        )
                        shelfStore.upsert(record)
                        record
                    } catch (e: Throwable) {
                        // 确认没上成书架才删原件；查不出来就留着，宁可多一份文件
                        if (created && runCatching { shelfStore.get(ssno) == null }.getOrDefault(false)) dest.delete()
                        throw e
                    }
                } }
            } finally {
                if (tmp.exists()) tmp.delete()
            }
        }

        private fun queryDisplayName(context: Context, uri: Uri): String? = runCatching {
            context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)
                ?.use { cursor ->
                    if (cursor.moveToFirst()) cursor.getString(0) else null
                }
        }.getOrNull() ?: uri.lastPathSegment?.substringAfterLast('/')
    }
}
