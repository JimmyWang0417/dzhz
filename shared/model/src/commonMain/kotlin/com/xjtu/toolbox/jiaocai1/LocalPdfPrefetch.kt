package com.xjtu.toolbox.jiaocai1

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.async
import kotlinx.coroutines.cancel
import kotlinx.coroutines.ensureActive

/**
 * 阅读器持有一个窗口，和翻页、关闭一样在主线程更新。IO 任务只返回页图长度，不留字节或位图。
 * 重叠页只查文件长度，缓存被清理、截断、写入失败时重新取。前台取页始终独立校验实际文件。
 */
class LocalPdfPrefetch(
    private val scope: CoroutineScope,
    private val keepFirstPage: Boolean = false,
    private val centerFirst: Boolean = false,
) {
    private data class Key(val book: String, val width: Int, val index: Int)
    private val pending = mutableMapOf<Key, Deferred<Long?>>()

    fun move(
        handle: Jiaocai1BookHandle,
        center: Int,
        width: Int,
        cachedSize: suspend (Int) -> Long?,
        load: suspend (Int) -> ByteArray?,
    ) {
        val range = center - 2..center + 2
        val indices = handle.pages.indices
        pending.entries.removeAll { (key, task) ->
            val retain = key.book == handle.ssno && key.width == width && key.index in indices &&
                (key.index in range || (keepFirstPage && key.index == 0 && task.isActive))
            if (!retain) task.cancel()
            !retain
        }
        // 串行渲染时先排当前页，再向两侧展开。
        val order = if (centerFirst) listOf(center, center + 1, center - 1, center + 2, center - 2) else range
        for (index in order) {
            if (index !in indices) continue
            val key = Key(handle.ssno, width, index)
            val previous = pending[key]
            if (previous?.isActive == true) continue
            pending[key] = scope.async {
                val size = previous?.takeUnless { it.isCancelled }?.await()
                // 读不到长度时按缓存未命中处理，让平台照常读取或重画这一页。
                if (size != null && tryPageIo { cachedSize(index) } == size) return@async size
                ensureActive()
                tryPageIo { load(index) }?.size?.toLong()?.takeIf { it > 0L }
            }
        }
    }

    private inline fun <T> tryPageIo(read: () -> T): T? = try {
        read()
    } catch (cancelled: CancellationException) {
        throw cancelled
    } catch (_: Exception) {
        null
    }

    /** 清理单本书时取消对应任务，其他书的窗口仍可继续使用。 */
    fun forget(book: String) {
        for (key in pending.keys.filter { it.book == book }) pending.remove(key)?.cancel()
    }

    fun close() {
        scope.cancel()
        pending.clear()
    }
}
