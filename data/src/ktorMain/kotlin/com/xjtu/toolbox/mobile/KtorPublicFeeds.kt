package com.xjtu.toolbox.mobile

import com.xjtu.toolbox.auth.ktorCampusPublicClient
import com.xjtu.toolbox.bus.BusApi
import com.xjtu.toolbox.calendar.SchoolCalendarSourceCore
import com.xjtu.toolbox.emptyroom.publicRoomSource
import com.xjtu.toolbox.faculty.FacultyKtor
import com.xjtu.toolbox.home.HomeStat
import com.xjtu.toolbox.home.PublicHomeCards
import com.xjtu.toolbox.home.PublicHomeFeeds
import io.github.dzhz.ui.platform.BitmapLruCache
import io.github.dzhz.ui.platform.decodeImage
import io.github.dzhz.ui.platform.decodeImageSize
import com.xjtu.toolbox.platform.keyValueStore
import com.xjtu.toolbox.schedule.ScheduleCacheStore
import com.xjtu.toolbox.yellowpage.mobileYellowPageApi
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

private val busApi by lazy { BusApi(ktorCampusPublicClient) }

internal fun publicHomeFeeds(
    cache: ScheduleCacheStore,
    publicRequest: suspend (String, String?) -> String,
    notices: suspend (PublicHomeCards) -> HomeStat?,
) = PublicHomeFeeds(
    notices = notices,
    bus = busApi,
    calendar = SchoolCalendarSourceCore(
        legacyBody = { keyValueStore("phone").getString("calendar") },
    ) { publicRequest(it, null) },
    yellowPage = mobileYellowPageApi(ktorCampusPublicClient, cache),
    rooms = publicRoomSource(ktorCampusPublicClient),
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
