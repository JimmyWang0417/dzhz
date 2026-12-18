package com.xjtu.toolbox.jiaocai1

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.io.files.Path
import kotlinx.io.files.SystemFileSystem
import kotlinx.io.buffered
import kotlinx.io.readByteArray
import kotlin.uuid.ExperimentalUuidApi
import kotlin.uuid.Uuid

/** Derived images use the existing on-disk layout and book-level trimming policy. */
internal class Jiaocai1PageDisk(
    private val root: suspend () -> Path,
    private val lastModified: (Path) -> Long,
) {
    private var writes = 0

    suspend fun read(ssno: String, name: String): ByteArray? = cacheOperation {
        val path = Path(book(ssno), "${name.sanitize()}.img")
        val size = fs.metadataOrNull(path)?.size ?: return null
        if (size !in 1L..DISK_CAP_BYTES) return null
        fs.source(path).buffered().use { it.readByteArray() }
    }.getOrNull()

    suspend fun write(ssno: String, name: String, bytes: ByteArray, first: Boolean) = lock.withLock {
        cacheOperation {
            val book = book(ssno)
            currentCoroutineContext().ensureActive()
            fs.createDirectories(book)
            atomicWrite(Path(book, "${name.sanitize()}.img"), bytes)
            if (first) writeMarker(ssno, name)
            if (++writes >= TRIM_EVERY) {
                writes = 0
                trim()
            }
        }
        Unit
    }

    suspend fun firstPageName(ssno: String): String? = cacheOperation {
        val path = Path(book(ssno), FIRST_PAGE_MARKER)
        val size = fs.metadataOrNull(path)?.size ?: return null
        if (size !in 1L..64L) return null
        fs.source(path).buffered().use { it.readByteArray().decodeToString().trim().ifEmpty { null } }
    }.getOrNull()

    suspend fun markFirstPage(ssno: String, name: String) = lock.withLock {
        cacheOperation { writeMarker(ssno, name) }
        Unit
    }

    suspend fun remove(ssno: String) = lock.withLock {
        cacheOperation { removeBook(book(ssno)) }
        Unit
    }

    suspend fun clearPartition() = lock.withLock {
        val directory = root()
        if (fs.exists(directory)) {
            fs.list(directory).filter { fs.metadataOrNull(it)?.isDirectory == true }.forEach(::removeBook)
            fs.delete(directory)
        }
    }

    private inline fun <T> cacheOperation(block: () -> T): Result<T> =
        try {
            Result.success(block())
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (failure: Exception) {
            Result.failure(failure)
        }

    private suspend fun book(ssno: String) = Path(root(), ssno.sanitize().also { require(it.isNotEmpty()) })

    private suspend fun writeMarker(ssno: String, name: String) {
        if (firstPageName(ssno) != name) atomicWrite(Path(book(ssno), FIRST_PAGE_MARKER), name.encodeToByteArray())
    }

    @OptIn(ExperimentalUuidApi::class)
    private fun atomicWrite(path: Path, bytes: ByteArray) {
        val staging = Path(checkNotNull(path.parent), ".${Uuid.random()}.tmp")
        try {
            fs.sink(staging).buffered().use { it.write(bytes) }
            fs.atomicMove(staging, path)
        } finally {
            fs.delete(staging, mustExist = false)
        }
    }

    private suspend fun trim() {
        val books = fs.list(root()).filter { fs.metadataOrNull(it)?.isDirectory == true }
        val sized = books.map { book -> book to fs.list(book).sumOf { fs.metadataOrNull(it)?.size ?: 0 } }
        var total = sized.sumOf { it.second }
        for ((book, size) in sized.sortedBy { lastModified(it.first) }) {
            if (total <= DISK_CAP_BYTES) break
            removeBook(book)
            total -= size
        }
    }

    private fun removeBook(book: Path) {
        if (!fs.exists(book)) return
        fs.list(book).filter { fs.metadataOrNull(it)?.isRegularFile == true }.forEach { fs.delete(it) }
        fs.delete(book)
    }

    private companion object {
        const val DISK_CAP_BYTES = 160L * 1024 * 1024
        const val TRIM_EVERY = 40
        const val FIRST_PAGE_MARKER = "first-page"
        val fs = SystemFileSystem
        val lock = Mutex()
        val unsafe = Regex("[^A-Za-z0-9_-]")
        fun String.sanitize() = replace(unsafe, "_")
    }
}
