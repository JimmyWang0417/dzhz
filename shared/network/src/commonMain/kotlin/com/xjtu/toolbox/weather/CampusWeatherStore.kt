package com.xjtu.toolbox.weather

import kotlin.concurrent.Volatile
import kotlinx.coroutines.withContext
import kotlinx.coroutines.Dispatchers
import com.xjtu.toolbox.profile.UsualCampus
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

/** 各端直接查 Open-Meteo，取常用校区的，每个校区分开存；成功后一小时内不再请求。 */
object CampusWeatherStore {
    private const val FRESH_SECONDS = 3600L
    private const val RETRY_SECONDS = 60L
    private val prefs by lazy { keyValueStore("campus_weather") }
    private val client by lazy { createToolboxClient() }
    private val mutex = Mutex()
    private val lastAttempts = mutableMapOf<String, Long>()
    private val updates = MutableStateFlow<CampusWeather?>(null)
    val snapshots = updates.asStateFlow()

    @Serializable
    private data class StoredWeather(val checkedAt: Long, val snapshot: CampusWeather)

    /** 以前只有兴庆，沿用原来的键。 */
    private fun keyOf(campus: String) = if (campus == UsualCampus.DEFAULT) "snapshot" else "snapshot_$campus"

    /** 取到过的也留在内存里：存不进去时照样能用。 */
    @Volatile
    private var kept: Map<String, StoredWeather> = emptyMap()

    private fun readStored(campus: String): StoredWeather? = kept[campus] ?: runCatching {
        prefs.getString(keyOf(campus))?.let { AppJson.decodeFromString<StoredWeather>(it) }
    }.getOrNull()

    /** 提醒和闲话可以从这里读盘，完全不触发网络。 */
    fun cached(now: Instant = Clock.System.now()): CampusWeather? {
        // 本机存储读不到时和没有天气一样
        val campus = runCatching { UsualCampus.of().campus }.getOrNull() ?: return null
        return (updates.value?.takeIf { it.campus == campus } ?: readStored(campus)?.snapshot)?.takeIf { it.isUsable(now) }
    }

    suspend fun refresh(): CampusWeather? = mutex.withLock {
        val now = Clock.System.now()
        val campus = withContext(Dispatchers.Default) { UsualCampus.of().campus }
        val stored = readStored(campus)
        val previous = stored?.snapshot?.takeIf { it.isUsable(now) }
        updates.value = previous
        if (previous != null && stored != null && now.epochSeconds - stored.checkedAt in 0 until FRESH_SECONDS) {
            return@withLock previous
        }
        if (lastAttempts[campus]?.let { now.epochSeconds - it in 0 until RETRY_SECONDS } == true) return@withLock previous
        val downloaded = try {
            withTimeoutOrNull(8_000) {
                val response = client.get(openMeteoUrl(campus))
                if (response.status.isSuccess()) response.body<OpenMeteoForecast>().toCampusWeather(Clock.System.now().epochSeconds, campus) else null
            }
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            null
        }
        val finishedAt = Clock.System.now()
        lastAttempts[campus] = finishedAt.epochSeconds
        val weather = if (downloaded != null && downloaded.isUsable(finishedAt) &&
            (previous == null || downloaded.fetchedAt >= previous.fetchedAt)
        ) {
            val entry = StoredWeather(finishedAt.epochSeconds, downloaded)
            kept = kept + (campus to entry)
            runCatching {
                prefs.putString(keyOf(campus), AppJson.encodeToString(StoredWeather.serializer(), entry))
            }
            downloaded
        } else {
            previous?.takeIf { it.isUsable(finishedAt) }
        }
        weather.also { updates.value = it }
    }
}
