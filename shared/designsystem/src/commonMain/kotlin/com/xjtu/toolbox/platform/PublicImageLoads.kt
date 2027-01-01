package com.xjtu.toolbox.platform

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit

/** Anonymous images only. Reuse the same loader for requests with the same fetch policy. */
class PublicImageLoads<T>(maxConcurrent: Int = 6) {
    private data class Request(val url: String, val loader: suspend (String) -> ByteArray?)
    private class Flight<T>(val task: Deferred<T>) {
        var readers = 0
    }

    private val lock = Any()
    private val supervisor = SupervisorJob()
    private val permits = Semaphore(maxConcurrent)
    private val downloads = mutableMapOf<Request, Flight<ByteArray?>>()
    private val decodes = mutableMapOf<Pair<Request, String>, Flight<T?>>()

    suspend fun read(
        url: String,
        variant: String,
        load: suspend (String) -> ByteArray?,
        decode: suspend (ByteArray) -> T?,
    ): T? {
        val request = Request(url, load)
        return decodes.join(request to variant) {
            val bytes = downloads.join(request) { permits.withPermit { load(url) } }
            bytes?.let { permits.withPermit { decode(it) } }
        }
    }

    private suspend fun <K, R> MutableMap<K, Flight<R>>.join(key: K, block: suspend () -> R): R {
        val context = currentCoroutineContext()
        context.ensureActive()
        // The first cell may scroll away before its neighbours. The last reader owns cancellation.
        val flight = synchronizedBlock(lock) {
            val running = get(key)?.takeUnless { it.task.isCompleted || it.task.isCancelled }
            val selected = running ?: Flight(
                CoroutineScope(context + supervisor).async(start = CoroutineStart.LAZY) { block() },
            ).also { fresh ->
                put(key, fresh)
                fresh.task.invokeOnCompletion {
                    synchronizedBlock(lock) { if (get(key) === fresh) remove(key) }
                }
            }
            selected.readers++
            selected
        }
        try {
            return flight.task.await()
        } finally {
            val last = synchronizedBlock(lock) {
                val empty = --flight.readers == 0
                if (empty && get(key) === flight) remove(key)
                empty
            }
            if (last) flight.task.cancel()
        }
    }
}
