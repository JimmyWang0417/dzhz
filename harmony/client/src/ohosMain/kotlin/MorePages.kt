package com.xjtu.toolbox.harmony

import com.xjtu.toolbox.bus.BusApi
import com.xjtu.toolbox.core.net.toolboxEngine
import com.xjtu.toolbox.emptyroom.publicRoomSource
import com.xjtu.toolbox.faculty.*
import com.xjtu.toolbox.platform.BitmapLruCache
import com.xjtu.toolbox.platform.decodeImage
import com.xjtu.toolbox.platform.decodeImageSize
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import com.xjtu.toolbox.platform.keyValueStore
import com.xjtu.toolbox.yellowpage.mobileYellowPageApi
import com.xjtu.toolbox.home.PublicHomeFeeds
import com.xjtu.toolbox.calendar.SchoolCalendarSourceCore
import com.xjtu.toolbox.schedule.ScheduleCacheStore
import io.ktor.client.HttpClient
import io.ktor.client.plugins.HttpTimeout

// No cookie storage or redirects. Account requests use an isolated CAS client.
internal val campusPublicClient by lazy {
    HttpClient(toolboxEngine()) {
        followRedirects = false
        install(HttpTimeout) {
            connectTimeoutMillis = 10_000
            requestTimeoutMillis = 20_000
        }
    }
}

private val busApi by lazy { BusApi(campusPublicClient) }

internal fun publicHomeFeeds(
    cache: ScheduleCacheStore,
    notices: suspend (com.xjtu.toolbox.home.PublicHomeCards) -> com.xjtu.toolbox.home.HomeStat?,
) = PublicHomeFeeds(
    notices = notices,
    bus = busApi,
    calendar = SchoolCalendarSourceCore(
        legacyBody = { keyValueStore("phone").getString("calendar") },
    ) { publicRequest(it) },
    yellowPage = mobileYellowPageApi(campusPublicClient, cache),
    rooms = publicRoomSource(campusPublicClient),
)

internal class FacultyImages(private val transport: FacultyKtor) {
    private val photos = BitmapLruCache(12L * 1024 * 1024)
    fun cached(url: String) = photos[url]

    suspend fun load(url: String) = withContext(Dispatchers.Default) {
        val bytes = transport.photo(url) ?: return@withContext null
        val size = decodeImageSize(bytes) ?: return@withContext null
        decodeImage(bytes, size, 720)
    }?.also { photos[url] = it }
}
