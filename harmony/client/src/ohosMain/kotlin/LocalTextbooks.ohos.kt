@file:OptIn(kotlinx.cinterop.ExperimentalForeignApi::class, kotlin.uuid.ExperimentalUuidApi::class)

package com.xjtu.toolbox.harmony

import com.xjtu.toolbox.jiaocai1.*
import com.xjtu.toolbox.platform.keyValueStore
import com.xjtu.toolbox.util.AppJson
import kotlinx.cinterop.addressOf
import kotlinx.cinterop.pointed
import kotlinx.cinterop.toKString
import kotlinx.cinterop.usePinned
import kotlinx.coroutines.*
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.Serializable
import platform.posix.*
import kotlin.time.Clock
import kotlin.uuid.Uuid

private const val MAX_PAGE_BYTES = 16 * 1024 * 1024
private val originals = Mutex()

internal val textbookShelf: Jiaocai1ShelfStore by lazy {
    JsonJiaocai1ShelfStore(keyValueStore("jiaocai1_shelf"), requirePersistence = true)
}

@Serializable private data class PickedPdf(val id: String, val name: String, val pages: Int)
@Serializable private data class PdfPageRequest(val id: String, val index: Int, val width: Int)

private val pdfDirectory get() = "${Host.directory}/textbook-pdfs"
private fun staged(token: String) = "$pdfDirectory/import-$token.pdf"
private fun original(id: String) = "$pdfDirectory/$id.pdf"
private suspend fun recoverOriginal(id: String, shelf: Jiaocai1ShelfStore = textbookShelf) {
    val target = original(id)
    val backup = "$target.removing"
    if (access(backup, F_OK) != 0) return
    if (access(target, F_OK) != 0 && shelf.get(LOCAL_PDF_PREFIX + id) != null) {
        check(rename(backup, target) == 0) { "本地 PDF 恢复失败" }
    } else {
        unlink(backup)
    }
}

internal suspend fun importLocalPdf(shelf: Jiaocai1ShelfStore): Jiaocai1ShelfRecord? {
    val token = Uuid.random().toString()
    try {
        val result = Host.call("pickPdf", token)
        if (result.isEmpty()) return null
        val picked = AppJson.decodeFromString<PickedPdf>(result)
        val ssno = LOCAL_PDF_PREFIX + picked.id
        val id = requireNotNull(LocalPdfPolicy.idOf(ssno))
        require(picked.pages > 0)
        currentCoroutineContext().ensureActive()
        return withContext(Dispatchers.Default + NonCancellable) {
            originals.withLock {
                recoverOriginal(id, shelf)
                val target = original(id)
                val created = access(target, F_OK) != 0
                if (created) check(rename(staged(token), target) == 0) { "保存 PDF 失败" }
                try {
                    val record = localPdfShelfRecord(ssno, LocalPdfPolicy.titleOf(picked.name), picked.pages,
                        Clock.System.now().toEpochMilliseconds(), shelf.get(ssno))
                    shelf.upsert(record)
                    record
                } catch (failure: Throwable) {
                    if (created && runCatching { shelf.get(ssno) == null }.getOrDefault(false)) unlink(target)
                    throw failure
                }
            }
        }
    } finally {
        // The host also removes staged output when the picker request is cancelled.
        withContext(Dispatchers.Default + NonCancellable) { unlink(staged(token)) }
    }
}

private val textbookPageCache = CompletableDeferred<String>()

internal suspend fun textbookPageCacheDirectory(): String =
    if (textbookPageCache.isCompleted) textbookPageCache.await()
    else Host.call("pdfPageCache", "").also { path ->
        require(path.startsWith('/') && path.endsWith("/textbook-pages"))
        textbookPageCache.complete(path)
    }

internal class HarmonyLocalPdfStore : LocalPdfBookStore {
    private val pages = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private val renders = Mutex()
    private val pending = mutableMapOf<Int, Job>()
    private suspend fun pageDirectory(id: String): String = "${textbookPageCacheDirectory()}/$id"

    override suspend fun openBook(ssno: String): Jiaocai1BookHandle? {
        val id = LocalPdfPolicy.idOf(ssno) ?: return null
        withContext(Dispatchers.Default) { originals.withLock { recoverOriginal(id) } }
        val count = Host.call("pdfPageCount", id).toIntOrNull()?.takeIf { it > 0 } ?: return null
        return LocalPdfPolicy.handle(ssno, count)
    }

    override suspend fun pageBytes(handle: Jiaocai1BookHandle, page: Jiaocai1Page): ByteArray? =
        render(handle.ssno, page.index, LocalPdfPolicy.renderWidth)

    override suspend fun coverBytes(url: String): ByteArray? = null

    override suspend fun cachedFirstPageBytes(ssno: String): ByteArray? {
        val id = LocalPdfPolicy.idOf(ssno) ?: return null
        val cache = "${pageDirectory(id)}/p_0_w${LocalPdfPolicy.renderWidth}.jpg"
        val bytes = withContext(Dispatchers.Default) { readPage(cache) }
        if (bytes != null) return bytes
        return try {
            render(ssno, 0, LocalPdfPolicy.thumbnailWidth)
        } catch (_: HostError) {
            null
        }
    }

    override fun prefetchWindow(handle: Jiaocai1BookHandle, center: Int) {
        val keep = (center - 2..center + 2).filter { it in handle.pages.indices }.toSet()
        pending.entries.removeAll { (index, job) ->
            if (index in keep || index == 0 && job.isActive) false
            else {
                job.cancel()
                true
            }
        }
        for (index in keep) {
            if (pending[index]?.isActive == true) continue
            pending[index] = pages.launch {
                try {
                    render(handle.ssno, index, LocalPdfPolicy.renderWidth)
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (_: Exception) {
                    // The visible page loader reports an error when the page is actually requested.
                }
            }
        }
    }

    override suspend fun evictBook(ssno: String) {
        val id = LocalPdfPolicy.idOf(ssno) ?: return
        renders.withLock {
            val path = pageDirectory(id)
            withContext(Dispatchers.Default) {
                val directory = opendir(path) ?: return@withContext
                try {
                    while (true) {
                        val entry = readdir(directory) ?: break
                        val name = entry.pointed.d_name.toKString()
                        if (name.startsWith("p_") && name.endsWith(".jpg")) unlink("$path/$name")
                    }
                } finally {
                    closedir(directory)
                }
                rmdir(path)
            }
        }
    }

    override suspend fun removeBook(ssno: String, deleteRow: suspend () -> Unit): Boolean {
        val id = LocalPdfPolicy.idOf(ssno) ?: return false
        val removed = withContext(Dispatchers.Default + NonCancellable) {
            originals.withLock {
                recoverOriginal(id)
                val source = original(id)
                val backup = "$source.removing"
                val exists = access(source, F_OK) == 0
                if (exists && rename(source, backup) != 0) return@withLock false
                try {
                    deleteRow()
                    if (exists) unlink(backup)
                    true
                } catch (failure: Throwable) {
                    if (exists) rename(backup, source)
                    throw failure
                }
            }
        }
        if (removed) withContext(NonCancellable) {
            try {
                evictBook(ssno)
            } catch (_: HostError) {
                // The original and shelf row have already been removed.
            }
        }
        return removed
    }

    override fun closePages() {
        pages.cancel()
        pending.clear()
    }

    private suspend fun render(ssno: String, index: Int, width: Int): ByteArray? = renders.withLock {
        val id = LocalPdfPolicy.idOf(ssno) ?: return null
        val directory = pageDirectory(id)
        val cache = "$directory/p_${index}_w$width.jpg"
        val saved = withContext(Dispatchers.Default) { readPage(cache) }
        if (saved != null) return saved
        val token = Uuid.random().toString()
        val result = "${textbookPageCacheDirectory()}/pdf-page-$token.jpg"
        try {
            val ok = Host.call("renderPdfPage", token, AppJson.encodeToString(PdfPageRequest(id, index, width)))
            if (ok != "1") return null
            return withContext(Dispatchers.Default) {
                val bytes = readPage(result) ?: return@withContext null
                mkdir(directory, 448u)
                rename(result, cache)
                bytes
            }
        } finally {
            withContext(Dispatchers.Default + NonCancellable) { unlink(result) }
        }
    }

    private fun readPage(path: String): ByteArray? {
        val input = fopen(path, "rb") ?: return null
        try {
            if (fseek(input, 0, SEEK_END) != 0) return null
            val size = ftell(input)
            if (size !in 4L..MAX_PAGE_BYTES.toLong()) return null
            rewind(input)
            val bytes = ByteArray(size.toInt())
            val total = bytes.usePinned { fread(it.addressOf(0), 1uL, bytes.size.toULong(), input) }
            if (total != bytes.size.toULong() || bytes[0] != 0xff.toByte() || bytes[1] != 0xd8.toByte()) return null
            return bytes
        } finally {
            fclose(input)
        }
    }
}
