package com.xjtu.toolbox.ios

import com.xjtu.toolbox.campus.iosCachesDirectory
import com.xjtu.toolbox.jiaocai1.Jiaocai1BookHandle
import com.xjtu.toolbox.jiaocai1.Jiaocai1Page
import com.xjtu.toolbox.jiaocai1.Jiaocai1ShelfRecord
import com.xjtu.toolbox.jiaocai1.Jiaocai1ShelfStore
import com.xjtu.toolbox.jiaocai1.JsonJiaocai1ShelfStore
import com.xjtu.toolbox.jiaocai1.LOCAL_PDF_PREFIX
import com.xjtu.toolbox.jiaocai1.LocalPdfBookStore
import com.xjtu.toolbox.jiaocai1.LocalPdfPolicy
import com.xjtu.toolbox.jiaocai1.localPdfShelfRecord
import com.xjtu.toolbox.jiaocai1.pageBytesOrNull
import com.xjtu.toolbox.platform.keyValueStore
import kotlin.coroutines.resume
import kotlin.math.sqrt
import kotlin.time.Clock
import kotlin.uuid.ExperimentalUuidApi
import kotlin.uuid.Uuid
import kotlinx.cinterop.addressOf
import kotlinx.cinterop.alloc
import kotlinx.cinterop.convert
import kotlinx.cinterop.memScoped
import kotlinx.cinterop.ptr
import kotlinx.cinterop.useContents
import kotlinx.cinterop.usePinned
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.IO
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.io.buffered
import kotlinx.io.files.Path
import kotlinx.io.files.SystemFileSystem
import kotlinx.io.readByteArray
import platform.CoreCrypto.CC_SHA256_CTX
import platform.CoreCrypto.CC_SHA256_Final
import platform.CoreCrypto.CC_SHA256_Init
import platform.CoreCrypto.CC_SHA256_Update
import platform.CoreGraphics.CGBitmapContextCreate
import platform.CoreGraphics.CGBitmapContextCreateImage
import platform.CoreGraphics.CGColorSpaceCreateDeviceRGB
import platform.CoreGraphics.CGColorSpaceRelease
import platform.CoreGraphics.CGContextConcatCTM
import platform.CoreGraphics.CGContextDrawPDFPage
import platform.CoreGraphics.CGContextFillRect
import platform.CoreGraphics.CGContextRelease
import platform.CoreGraphics.CGContextScaleCTM
import platform.CoreGraphics.CGContextSetInterpolationQuality
import platform.CoreGraphics.CGContextSetRGBFillColor
import platform.CoreGraphics.CGDataProviderCreateWithFilename
import platform.CoreGraphics.CGDataProviderRelease
import platform.CoreGraphics.CGImageAlphaInfo
import platform.CoreGraphics.CGImageRelease
import platform.CoreGraphics.CGPDFDocumentCreateWithProvider
import platform.CoreGraphics.CGPDFDocumentGetNumberOfPages
import platform.CoreGraphics.CGPDFDocumentGetPage
import platform.CoreGraphics.CGPDFDocumentIsUnlocked
import platform.CoreGraphics.CGPDFDocumentRef
import platform.CoreGraphics.CGPDFDocumentRelease
import platform.CoreGraphics.CGPDFPageGetBoxRect
import platform.CoreGraphics.CGPDFPageGetDrawingTransform
import platform.CoreGraphics.CGPDFPageGetRotationAngle
import platform.CoreGraphics.CGRectMake
import platform.CoreGraphics.kCGInterpolationHigh
import platform.CoreGraphics.kCGPDFCropBox
import platform.Foundation.NSApplicationSupportDirectory
import platform.Foundation.NSFileManager
import platform.Foundation.NSSearchPathForDirectoriesInDomains
import platform.Foundation.NSURL
import platform.Foundation.NSUserDomainMask
import platform.UIKit.UIDocumentPickerDelegateProtocol
import platform.UIKit.UIDocumentPickerViewController
import platform.UIKit.UIImage
import platform.UIKit.UIImageJPEGRepresentation
import platform.UniformTypeIdentifiers.UTTypePDF
import platform.darwin.NSObject

/** 书架整台手机一份，与安卓、桌面同名；登录与否都看得到自己导入的 PDF。 */
internal val iosTextbookShelf: Jiaocai1ShelfStore by lazy {
    JsonJiaocai1ShelfStore(keyValueStore("jiaocai1_shelf"), requirePersistence = true)
}

/** 能直接给用户看的导入失败原因。 */
internal class IosPdfException(message: String) : Exception(message)

/** 导入、删除原件串行做，两边同时动同一份不会一个删、一个以为还在。 */
private val originals = Mutex()

/** 导入的 PDF 取不回来，放在会进备份的 Application Support。 */
private val pdfDirectory: Path by lazy {
    val base = NSSearchPathForDirectoriesInDomains(NSApplicationSupportDirectory, NSUserDomainMask, true).firstOrNull() as? String
    Path(checkNotNull(base) { "无法访问应用目录" }, "textbook-pdfs")
}

private fun originalOf(id: String) = Path(pdfDirectory, "$id.pdf")
private fun removingOf(id: String) = Path(pdfDirectory, "$id.pdf.removing")

/** 上次删到一半 App 被关掉：书架上还有这本就把原件放回来，没有就删干净。 */
private suspend fun recoverOriginal(id: String) {
    val removing = removingOf(id)
    if (!SystemFileSystem.exists(removing)) return
    if (!SystemFileSystem.exists(originalOf(id)) && iosTextbookShelf.get(LOCAL_PDF_PREFIX + id) != null) {
        SystemFileSystem.atomicMove(removing, originalOf(id))
    } else {
        SystemFileSystem.delete(removing, mustExist = false)
    }
}

private class IosPdfPicker(private val onResult: (NSURL?) -> Unit) : NSObject(), UIDocumentPickerDelegateProtocol {
    override fun documentPicker(controller: UIDocumentPickerViewController, didPickDocumentsAtURLs: List<*>) =
        onResult(didPickDocumentsAtURLs.firstOrNull() as? NSURL)

    override fun documentPickerWasCancelled(controller: UIDocumentPickerViewController) = onResult(null)
}

/** 选择器只持弱引用，开着的时候要自己留着。 */
private var pdfPicker: IosPdfPicker? = null

/** 用户取消时返回 null；选中的已经由系统复制进 App 的临时目录。 */
private suspend fun pickPdf(): NSURL? = withContext(Dispatchers.Main) {
    suspendCancellableCoroutine { continuation ->
        val delegate = IosPdfPicker { url ->
            pdfPicker = null
            if (continuation.isActive) continuation.resume(url)
        }
        pdfPicker = delegate
        val picker = UIDocumentPickerViewController(forOpeningContentTypes = listOf(UTTypePDF), asCopy = true)
        picker.delegate = delegate
        if (!presentIos(picker)) {
            pdfPicker = null
            continuation.resume(null)
        }
    }
}

/** 选一份 PDF 放进书架。同一份文件再导入只更新书架上那一条。 */
internal suspend fun importIosPdf(shelf: Jiaocai1ShelfStore): Jiaocai1ShelfRecord? {
    val picked = pickPdf()?.path?.let { Path(it) } ?: return null
    return withContext(Dispatchers.IO) {
        try {
            val size = SystemFileSystem.metadataOrNull(picked)?.size ?: throw IosPdfException("无法读取所选文件")
            if (size > LocalPdfPolicy.maxImportBytes) {
                throw IosPdfException("文件超过 ${LocalPdfPolicy.maxImportBytes / (1024 * 1024)} MB，无法导入")
            }
            val pages = withPdf(picked.toString()) { document ->
                if (!CGPDFDocumentIsUnlocked(document)) throw IosPdfException("该 PDF 已加密，无法导入")
                CGPDFDocumentGetNumberOfPages(document).toInt()
            } ?: throw IosPdfException("所选文件不是有效的 PDF")
            if (pages <= 0) throw IosPdfException("该 PDF 没有页面")
            val id = fileHash(picked).take(16)
            currentCoroutineContext().ensureActive()
            withContext(NonCancellable) { originals.withLock { addOriginal(shelf, id, picked, pages) } }
        } finally {
            withContext(NonCancellable) { runCatching { SystemFileSystem.delete(picked, mustExist = false) } }
        }
    }
}

private suspend fun addOriginal(shelf: Jiaocai1ShelfStore, id: String, picked: Path, pages: Int): Jiaocai1ShelfRecord {
    SystemFileSystem.createDirectories(pdfDirectory)
    recoverOriginal(id)
    val target = originalOf(id)
    val created = !SystemFileSystem.exists(target)
    if (created) SystemFileSystem.atomicMove(picked, target)
    val ssno = LOCAL_PDF_PREFIX + id
    try {
        val record = localPdfShelfRecord(
            ssno, LocalPdfPolicy.titleOf(picked.name), pages, Clock.System.now().toEpochMilliseconds(), shelf.get(ssno),
        )
        shelf.upsert(record)
        return record
    } catch (failure: Throwable) {
        // 书架没记上就别留一份找不到的原件
        if (created) SystemFileSystem.delete(target, mustExist = false)
        throw failure
    }
}

/** 按内容认文件：分块读，几百兆的扫描件也不整份进内存。 */
private suspend fun fileHash(path: Path): String {
    val caller = currentCoroutineContext()
    return SystemFileSystem.source(path).buffered().use { source ->
        memScoped {
            val state = alloc<CC_SHA256_CTX>()
            CC_SHA256_Init(state.ptr)
            val block = ByteArray(256 * 1024)
            while (true) {
                caller.ensureActive()
                val count = source.readAtMostTo(block)
                if (count < 0) break
                if (count > 0) block.usePinned { CC_SHA256_Update(state.ptr, it.addressOf(0), count.convert()) }
            }
            val digest = UByteArray(32)
            digest.usePinned { CC_SHA256_Final(it.addressOf(0), state.ptr) }
            digest.joinToString("") { it.toString(16).padStart(2, '0') }
        }
    }
}

/** 打开本地 PDF 用一次就关；系统按需读盘，不会整份载入。打不开返回 null。 */
private inline fun <T : Any> withPdf(path: String, use: (CGPDFDocumentRef) -> T?): T? {
    val provider = CGDataProviderCreateWithFilename(path) ?: return null
    val document = CGPDFDocumentCreateWithProvider(provider)
    CGDataProviderRelease(provider)
    if (document == null) return null
    try {
        return use(document)
    } finally {
        CGPDFDocumentRelease(document)
    }
}

/** 把一页画成 JPEG。宽度到 [width] 为止，长图再按总像素数压一压。 */
private fun renderPage(path: String, index: Int, width: Int): ByteArray? = withPdf(path) { document ->
    val page = CGPDFDocumentGetPage(document, (index + 1).toULong()) ?: return@withPdf null
    val turned = CGPDFPageGetRotationAngle(page) % 180 != 0
    val (pageWidth, pageHeight) = CGPDFPageGetBoxRect(page, kCGPDFCropBox).useContents {
        if (turned) size.height to size.width else size.width to size.height
    }
    if (pageWidth <= 0.0 || pageHeight <= 0.0) return@withPdf null
    val scale = minOf(width / pageWidth, sqrt(LocalPdfPolicy.maxPixels / (pageWidth * pageHeight)))
    val pixelWidth = (pageWidth * scale).toInt().coerceAtLeast(1)
    val pixelHeight = (pageHeight * scale).toInt().coerceAtLeast(1)

    val colors = CGColorSpaceCreateDeviceRGB()
    val canvas = CGBitmapContextCreate(
        null, pixelWidth.toULong(), pixelHeight.toULong(), 8uL, 0uL, colors,
        CGImageAlphaInfo.kCGImageAlphaNoneSkipLast.value,
    )
    CGColorSpaceRelease(colors)
    if (canvas == null) return@withPdf null
    try {
        // PDF 没有底色，先铺白
        CGContextSetRGBFillColor(canvas, 1.0, 1.0, 1.0, 1.0)
        CGContextFillRect(canvas, CGRectMake(0.0, 0.0, pixelWidth.toDouble(), pixelHeight.toDouble()))
        CGContextSetInterpolationQuality(canvas, kCGInterpolationHigh)
        // 系统给的变换管裁剪框偏移和旋转，但只缩不放，放大自己来
        CGContextScaleCTM(canvas, scale, scale)
        CGContextConcatCTM(
            canvas,
            CGPDFPageGetDrawingTransform(page, kCGPDFCropBox, CGRectMake(0.0, 0.0, pageWidth, pageHeight), 0, true),
        )
        CGContextDrawPDFPage(canvas, page)
        val image = CGBitmapContextCreateImage(canvas) ?: return@withPdf null
        try {
            UIImageJPEGRepresentation(UIImage(cGImage = image), LocalPdfPolicy.jpegQuality / 100.0)?.toByteArray()
        } finally {
            CGImageRelease(image)
        }
    } finally {
        CGContextRelease(canvas)
    }
}

/** 本机导入的 PDF：原件一直留着，画好的页图放 Caches，系统清掉了就重画。 */
internal class IosLocalPdfStore : LocalPdfBookStore {
    private val prefetch = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private val pending = mutableMapOf<Int, Job>()

    /** 一次只画一页：大图各占几十兆内存，几页一起画会被系统杀掉。 */
    private val rendering = Mutex()

    override suspend fun openBook(ssno: String): Jiaocai1BookHandle? {
        val id = LocalPdfPolicy.idOf(ssno) ?: return null
        val pages = withContext(Dispatchers.IO) {
            originals.withLock { recoverOriginal(id) }
            withPdf(originalOf(id).toString()) { CGPDFDocumentGetNumberOfPages(it).toInt() }
        }
        return pages?.takeIf { it > 0 }?.let { LocalPdfPolicy.handle(ssno, it) }
    }

    override suspend fun pageBytes(handle: Jiaocai1BookHandle, page: Jiaocai1Page): ByteArray? =
        render(handle.ssno, page.index, LocalPdfPolicy.renderWidth)

    override suspend fun coverBytes(url: String): ByteArray? = null

    override suspend fun cachedFirstPageBytes(ssno: String): ByteArray? {
        val id = LocalPdfPolicy.idOf(ssno) ?: return null
        return withContext(Dispatchers.IO) { readCached(cacheOf(id, 0, LocalPdfPolicy.renderWidth)) }
            ?: render(ssno, 0, LocalPdfPolicy.thumbnailWidth)
    }

    override fun prefetchWindow(handle: Jiaocai1BookHandle, center: Int) {
        val keep = (center - 2..center + 2).filter { it in handle.pages.indices }.toSet()
        pending.keys.filterNot { it in keep }.forEach { pending.remove(it)?.cancel() }
        for (index in keep) {
            if (pending[index]?.isActive == true) continue
            pending[index] = prefetch.launch { pageBytesOrNull(handle, handle.pages[index]) }
        }
    }

    override suspend fun evictBook(ssno: String) {
        val id = LocalPdfPolicy.idOf(ssno) ?: return
        rendering.withLock {
            withContext(Dispatchers.IO) { NSFileManager.defaultManager.removeItemAtPath(cacheDirectory(id).toString(), null) }
        }
    }

    /** 先把原件挪开再删书架那一行，哪一步没成都能退回来。 */
    override suspend fun removeBook(ssno: String, deleteRow: suspend () -> Unit): Boolean {
        val id = LocalPdfPolicy.idOf(ssno) ?: return false
        withContext(NonCancellable + Dispatchers.IO) {
            originals.withLock {
                recoverOriginal(id)
                val source = originalOf(id)
                val removing = removingOf(id)
                val exists = SystemFileSystem.exists(source)
                if (exists) SystemFileSystem.atomicMove(source, removing)
                try {
                    deleteRow()
                } catch (failure: Throwable) {
                    if (exists) SystemFileSystem.atomicMove(removing, source)
                    throw failure
                }
                SystemFileSystem.delete(removing, mustExist = false)
            }
            evictBook(ssno)
        }
        return true
    }

    override fun closePages() {
        prefetch.cancel()
        pending.clear()
    }

    private suspend fun render(ssno: String, index: Int, width: Int): ByteArray? {
        val id = LocalPdfPolicy.idOf(ssno) ?: return null
        return withContext(Dispatchers.IO) {
            rendering.withLock {
                val cache = cacheOf(id, index, width)
                readCached(cache) ?: renderPage(originalOf(id).toString(), index, width)?.also { writeCached(cache, it) }
            }
        }
    }

    private fun cacheDirectory(id: String) = Path(iosCachesDirectory(), "textbook-pages", id)
    private fun cacheOf(id: String, index: Int, width: Int) = Path(cacheDirectory(id), "p_${index}_w$width.jpg")

    private fun readCached(path: Path): ByteArray? = runCatching {
        if (!SystemFileSystem.exists(path)) return null
        SystemFileSystem.source(path).buffered().use { it.readByteArray() }.takeIf { it.isNotEmpty() }
    }.getOrNull()

    /** 缓存写不进去（空间不够）不影响看书。先写旁边再改名，不会留下半张图。 */
    @OptIn(ExperimentalUuidApi::class)
    private fun writeCached(path: Path, bytes: ByteArray) {
        val part = Path("$path.${Uuid.random()}.part")
        runCatching {
            path.parent?.let { SystemFileSystem.createDirectories(it) }
            SystemFileSystem.sink(part).buffered().use { it.write(bytes) }
            SystemFileSystem.atomicMove(part, path)
        }.onFailure { runCatching { SystemFileSystem.delete(part, mustExist = false) } }
    }
}
