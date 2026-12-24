package com.xjtu.toolbox.library

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.io.buffered
import kotlinx.io.files.Path
import kotlinx.io.files.SystemFileSystem
import kotlinx.io.readByteArray
import kotlin.time.Clock
import kotlin.uuid.ExperimentalUuidApi
import kotlin.uuid.Uuid

/** 仅缓存公开楼层平面图，沿用安卓原有目录、文件名与过期策略。 */
class LibraryPlanCache(
    private val cacheRoot: suspend () -> String,
    private val modifiedMillis: (String) -> Long,
    private val now: () -> Long = { Clock.System.now().toEpochMilliseconds() },
) {
    @OptIn(ExperimentalUuidApi::class)
    suspend fun get(name: String, download: suspend (String) -> ByteArray?): ByteArray? {
        if (!LibraryService.IMAGE_NAME.matches(name)) return null
        currentCoroutineContext().ensureActive()
        val file = try {
            Path(cacheRoot(), DIRECTORY, name)
        } catch (cancel: CancellationException) {
            throw cancel
        } catch (_: Exception) {
            return download(name)
        }
        val fs = SystemFileSystem
        try {
            if (fs.metadataOrNull(file)?.isRegularFile == true && now() - modifiedMillis(file.toString()) in 0L until MAX_AGE_MS) {
                val bytes = fs.source(file).buffered().use { it.readByteArray() }
                if (bytes.isNotEmpty()) return bytes
            }
        } catch (cancel: CancellationException) {
            throw cancel
        } catch (_: Exception) {
            // 系统随时可能回收缓存文件。
        }
        currentCoroutineContext().ensureActive()
        val bytes = download(name) ?: return null
        currentCoroutineContext().ensureActive()
        if (bytes.isEmpty()) return null
        try {
            val dir = checkNotNull(file.parent)
            fs.createDirectories(dir)
            val tmp = Path(dir, ".${Uuid.random()}.tmp")
            try {
                fs.sink(tmp).buffered().use { it.write(bytes) }
                currentCoroutineContext().ensureActive()
                fs.atomicMove(tmp, file)
            } finally {
                fs.delete(tmp, mustExist = false)
            }
        } catch (cancel: CancellationException) {
            throw cancel
        } catch (_: Exception) {
            // 写缓存失败不能掩盖已成功下载的平面图。
        }
        return bytes
    }

    companion object {
        const val DIRECTORY = "library_plan"
        private const val MAX_AGE_MS = 7L * 24 * 3600 * 1000
    }
}
