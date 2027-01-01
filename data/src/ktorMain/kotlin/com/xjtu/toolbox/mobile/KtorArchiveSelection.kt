package com.xjtu.toolbox.mobile

/** One picker result. Reopening even the same file starts a new preview lifetime. */
internal class KtorArchiveSelection(private val entries: Map<String, String>) {
    @kotlin.concurrent.Volatile
    var open = true
        private set

    fun close() {
        open = false
    }

    /** The caller starts and publishes on the UI thread. Preparation may suspend off-thread. */
    suspend fun <T> preview(prepare: suspend (Map<String, String>) -> T, publish: (T) -> Unit) {
        if (!open) return
        val outcome = prepare(entries)
        if (open) publish(outcome)
    }
}
