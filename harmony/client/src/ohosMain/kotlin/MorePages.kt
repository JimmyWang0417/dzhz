package com.xjtu.toolbox.harmony

import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.lifecycle.viewmodel.compose.viewModel
import com.xjtu.toolbox.bus.BusApi
import com.xjtu.toolbox.bus.BusScreen
import com.xjtu.toolbox.core.net.toolboxEngine
import com.xjtu.toolbox.emptyroom.EmptyRoomScreen
import com.xjtu.toolbox.error.FriendlyError
import com.xjtu.toolbox.library.LibraryScreen
import com.xjtu.toolbox.nav.AppRoute
import com.xjtu.toolbox.notification.NotificationScreen
import com.xjtu.toolbox.platform.keyValueStore
import com.xjtu.toolbox.yellowpage.YellowPageApi
import com.xjtu.toolbox.yellowpage.YellowPageScreen
import com.xjtu.toolbox.zyxf.HarmonyStudyHost
import com.xjtu.toolbox.zyxf.ZyxfBrowseScreen
import com.xjtu.toolbox.zyxf.ZyxfBrowseViewModel
import io.ktor.client.HttpClient
import io.ktor.client.plugins.HttpTimeout

internal val moreRoutes: Set<AppRoute> = setOf(
    AppRoute.Notification, AppRoute.Library, AppRoute.YellowPage,
    AppRoute.CampusBus, AppRoute.Zyxf, AppRoute.EmptyRoom,
)

// No cookie storage or redirects. Authenticated requests stay in ArkWeb/RCP.
internal val campusPublicClient by lazy {
    HttpClient(toolboxEngine()) {
        followRedirects = false
        install(HttpTimeout) {
            connectTimeoutMillis = 10_000
            requestTimeoutMillis = 20_000
        }
    }
}

@Composable
internal fun MorePage(route: AppRoute, onBack: () -> Unit, onNavigate: (AppRoute) -> Unit) {
    val hints = remember { keyValueStore("campus_hints") }
    when (route) {
        AppRoute.CampusBus -> BusScreen(remember { BusApi(campusPublicClient) }, onBack)
        AppRoute.YellowPage -> YellowPageScreen(remember { YellowPageApi(campusPublicClient) }, onBack) {
            FriendlyError.of(it, "查询黄页")
        }
        AppRoute.Notification -> NotificationScreen(remember { PhoneNotices() }, onBack, onNavigate)
        AppRoute.Library -> {
            val source = remember { PhoneLibrary() }
            LibraryScreen(
                source = source,
                onBack = onBack,
                showFirstUseHint = !hints.getBoolean("library", false),
                onFirstUseHintRead = { hints.putBoolean("library", true) },
            )
        }
        AppRoute.EmptyRoom -> EmptyRoomScreen(
            source = remember { PhoneRooms() },
            onOpenSchoolQuery = { onNavigate(AppRoute.Browser("$JW/kxjas/*default/index.do")) },
            accountType = null,
            onBack = onBack,
            showCdnTip = !hints.getBoolean("rooms", false),
            onCdnTipRead = { hints.putBoolean("rooms", true) },
        )
        AppRoute.Zyxf -> {
            val vm: ZyxfBrowseViewModel = viewModel { ZyxfBrowseViewModel(HarmonyStudyHost) }
            ZyxfBrowseScreen(vm, onBack = onBack)
        }
        else -> error("Unknown campus service")
    }
}
