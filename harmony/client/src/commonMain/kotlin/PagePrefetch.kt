package com.xjtu.toolbox.harmony

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

/** Main-thread confined. Remember successes only within the window, never retain page bytes. */
internal class PagePrefetch(private val scope: CoroutineScope) {
    private data class Key(val book: String, val page: Int, val width: Int)
    private val entries = mutableMapOf<Key, Job>()

    fun move(book: String, center: Int, count: Int, width: Int, read: suspend (Int) -> Boolean) {
        val window = (center - 2..center + 2)
        discard { it.book != book || it.width != width || it.page !in window || it.page !in 0 until count }
        for (offset in listOf(0, 1, -1, 2, -2)) {
            val index = center + offset
            if (index !in 0 until count) continue
            val key = Key(book, index, width)
            if (entries[key]?.isCancelled == false) continue
            val job = scope.launch(start = CoroutineStart.LAZY) {
                var success = false
                try {
                    success = read(index)
                } finally {
                    if (!success && entries[key] === coroutineContext[Job]) entries.remove(key)
                }
            }
            entries[key] = job
            job.start()
        }
    }

    fun forget(book: String? = null) = discard { book == null || it.book == book }

    private fun discard(remove: (Key) -> Boolean) {
        // Remove before cancellation. An old completion must not remove its replacement.
        for (key in entries.keys.filter(remove)) entries.remove(key)?.cancel()
    }
}
