package com.xjtu.toolbox.weather

import com.xjtu.toolbox.core.net.createToolboxClient
import com.xjtu.toolbox.platform.keyValueStore
import com.xjtu.toolbox.util.AppJson
import io.ktor.client.call.body
import io.ktor.client.request.get
import io.ktor.http.isSuccess
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.Serializable
import kotlin.time.Clock
import kotlin.time.Instant

/** 各端直接查 Open-Meteo，成功后一小时内不再请求。 */
object CampusWeatherStore {
    private const val FRESH_SECONDS = 3600L
    private const val RETRY_SECONDS = 60L
    private val prefs by lazy { keyValueStore("campus_weather") }
    private val client by lazy { createToolboxClient() }
    private val mutex = Mutex()
    private var lastAttempt: Long? = null
    private var cachedEntry: StoredWeather? = null
    private val updates = MutableStateFlow<CampusWeather?>(null)
    val snapshots = updates.asStateFlow()

    @Serializable
    private data class StoredWeather(val checkedAt: Long, val snapshot: CampusWeather)

    private fun readStored(): StoredWeather? = runCatching {
        prefs.getString("snapshot")?.let { AppJson.decodeFromString<StoredWeather>(it) }
    }.getOrNull()

    /** 提醒和闲话可以从这里读盘，完全不触发网络。 */
    fun cached(now: Instant = Clock.System.now()): CampusWeather? =
        (updates.value ?: readStored()?.snapshot)?.takeIf { it.isUsable(now) }

    suspend fun refresh(): CampusWeather? = mutex.withLock {
        val now = Clock.System.now()
        val stored = cachedEntry ?: readStored()?.also { cachedEntry = it }
        val previous = stored?.snapshot?.takeIf { it.isUsable(now) }
        updates.value = previous
        if (previous != null && stored != null && now.epochSeconds - stored.checkedAt in 0 until FRESH_SECONDS) {
            return@withLock previous
        }
        if (lastAttempt?.let { now.epochSeconds - it in 0 until RETRY_SECONDS } == true) return@withLock previous
        val downloaded = try {
            withTimeoutOrNull(8_000) {
                val response = client.get(OPEN_METEO_URL)
                if (response.status.isSuccess()) response.body<OpenMeteoForecast>().toCampusWeather(Clock.System.now().epochSeconds) else null
            }
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            null
        }
        val finishedAt = Clock.System.now()
        lastAttempt = finishedAt.epochSeconds
        val weather = if (downloaded != null && downloaded.isUsable(finishedAt) &&
            (previous == null || downloaded.fetchedAt >= previous.fetchedAt)
        ) {
            val entry = StoredWeather(finishedAt.epochSeconds, downloaded)
            cachedEntry = entry
            runCatching {
                prefs.putString("snapshot", AppJson.encodeToString(StoredWeather.serializer(), entry))
            }
            downloaded
        } else {
            previous?.takeIf { it.isUsable(finishedAt) }
        }
        weather.also { updates.value = it }
    }
}
