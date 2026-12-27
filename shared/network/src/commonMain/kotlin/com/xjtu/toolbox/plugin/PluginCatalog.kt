package com.xjtu.toolbox.plugin

import com.xjtu.toolbox.network.l10n.NetworkStrings
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.io.IOException
import kotlin.concurrent.Volatile

class PluginCatalog(
    private val readCache: () -> String?,
    private val writeCache: (String) -> Unit,
    private val failureReason: (IOException) -> String,
    private val fetch: suspend (url: String, accept: String) -> String,
) {
    class Loaded(val index: MarketIndex, val staleReason: String? = null)

    private val lock = Mutex()
    @Volatile private var memory: Pair<String, MarketIndex>? = null

    fun cached(url: String): MarketIndex? = memory?.takeIf { it.first == url }?.second

    suspend fun load(url: String, force: Boolean): Loaded = lock.withLock {
        currentCoroutineContext().ensureActive()
        if (!force) cached(url)?.let { return@withLock Loaded(it) }
        val diskIndex = bestEffort {
            readCache()?.takeIf { it.startsWith("$url\n") }?.substringAfter('\n')?.let(MarketIndexParser::parse)
        }
        val (text, index) = try {
            val body = fetch(url, "application/json")
            body to MarketIndexParser.parse(body)
        } catch (e: IOException) {
            currentCoroutineContext().ensureActive()
            diskIndex?.let { return@withLock Loaded(it, NetworkStrings.current.pluginCatalogStaleSuffix(failureReason(e))) }
            throw IOException(failureReason(e), e)
        }
        currentCoroutineContext().ensureActive()
        memory = url to index
        bestEffort { writeCache("$url\n$text") }
        Loaded(index)
    }

    private inline fun <T> bestEffort(block: () -> T): T? = try {
        block()
    } catch (e: CancellationException) {
        throw e
    } catch (_: Exception) {
        null
    }
}
