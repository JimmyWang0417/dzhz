package com.xjtu.toolbox.harmony

import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.remember
import com.xjtu.toolbox.bus.BusApi
import com.xjtu.toolbox.bus.BusScreen
import com.xjtu.toolbox.core.net.toolboxEngine
import com.xjtu.toolbox.auth.AccountType
import com.xjtu.toolbox.emptyroom.publicRoomSource
import com.xjtu.toolbox.emptyroom.EmptyRoomScreen
import com.xjtu.toolbox.faculty.*
import com.xjtu.toolbox.library.LibraryScreen
import com.xjtu.toolbox.platform.BitmapLruCache
import com.xjtu.toolbox.platform.decodeImage
import com.xjtu.toolbox.platform.decodeImageSize
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import com.xjtu.toolbox.nav.AppRoute
import com.xjtu.toolbox.notification.NotificationScreen
import com.xjtu.toolbox.platform.keyValueStore
import com.xjtu.toolbox.yellowpage.mobileYellowPageApi
import com.xjtu.toolbox.home.PublicHomeFeeds
import com.xjtu.toolbox.calendar.SchoolCalendarSourceCore
import com.xjtu.toolbox.schedule.ScheduleCacheStore
import com.xjtu.toolbox.settings.SettingsStore
import com.xjtu.toolbox.yellowpage.YellowPageScreen
import io.ktor.client.HttpClient
import io.ktor.client.plugins.HttpTimeout

internal val moreRoutes: Set<AppRoute> = setOf(
    AppRoute.Notification, AppRoute.Library, AppRoute.YellowPage,
    AppRoute.CampusBus, AppRoute.EmptyRoom, AppRoute.Faculty,
)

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

internal fun publicHomeFeeds(cache: ScheduleCacheStore) = PublicHomeFeeds(
    bus = busApi,
    calendar = SchoolCalendarSourceCore(
        legacyBody = { keyValueStore("phone").getString("calendar") },
    ) { publicRequest(it) },
    yellowPage = mobileYellowPageApi(campusPublicClient, cache),
    rooms = publicRoomSource(campusPublicClient),
)

@Composable
internal fun MorePage(
    route: AppRoute,
    onBack: () -> Unit,
    onNavigate: (AppRoute) -> Unit,
    publicFeeds: PublicHomeFeeds,
    accountType: AccountType,
    onAskAgent: (com.xjtu.toolbox.agent.AgentForward) -> Unit,
) {
    val hints = remember { keyValueStore("campus_hints") }
    when (route) {
        AppRoute.Faculty -> {
            val transport = remember { FacultyKtor(campusPublicClient.engine) }
            DisposableEffect(transport) { onDispose { transport.close() } }
            val photos = remember { BitmapLruCache(12L * 1024 * 1024) }
            FacultyScreen(
                source = remember { FacultyDirectSource(transport) },
                onBack = onBack,
                onOpenUrl = { onNavigate(AppRoute.Browser(it)) },
                photo = { member, modifier ->
                    FacultyPhotoContent(
                        member, modifier, FacultyDirectSource.absoluteUrl(member.picUrl), photos::get,
                    ) { url ->
                        withContext(Dispatchers.Default) {
                            val bytes = transport.photo(url) ?: return@withContext null
                            val size = decodeImageSize(bytes) ?: return@withContext null
                            decodeImage(bytes, size, 720)
                        }?.also { photos[url] = it }
                    }
                },
            )
        }
        AppRoute.CampusBus -> BusScreen(publicFeeds.bus, onBack)
        AppRoute.YellowPage -> YellowPageScreen(
            api = publicFeeds.yellowPage,
            onBack = onBack,
        )
        AppRoute.Notification -> NotificationScreen(remember { PhoneNotices() }, onBack, onNavigate, onAskAgent = onAskAgent)
        AppRoute.Library -> {
            val source = remember { PhoneLibrary() }
            LibraryScreen(
                source = source,
                onBack = onBack,
                showFirstUseHint = !hints.getBoolean("library", false),
                onFirstUseHintRead = { hints.putBoolean("library", true) },
            )
        }
        AppRoute.EmptyRoom -> {
            val settings = remember { SettingsStore() }
            val legacyRead = remember { hints.getBoolean("rooms", false) }
            EmptyRoomScreen(
                source = publicFeeds.rooms,
                accountType = accountType,
                onBack = onBack,
                showCdnTip = !settings.hasReadEmptyRoomCdnTip && !legacyRead,
                onCdnTipRead = { settings.hasReadEmptyRoomCdnTip = true },
            )
        }
        else -> error("Unknown campus service")
    }
}
