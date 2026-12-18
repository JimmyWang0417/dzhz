package com.xjtu.toolbox.nav

import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import com.xjtu.toolbox.agent.AgentForward
import com.xjtu.toolbox.auth.AccountType
import com.xjtu.toolbox.bus.BusScreen
import com.xjtu.toolbox.bus.BusSource
import com.xjtu.toolbox.emptyroom.EmptyRoomScreen
import com.xjtu.toolbox.emptyroom.EmptyRoomSource
import com.xjtu.toolbox.faculty.FacultyMember
import com.xjtu.toolbox.faculty.FacultyScreen
import com.xjtu.toolbox.faculty.FacultySource
import com.xjtu.toolbox.notification.NoticeSource
import com.xjtu.toolbox.notification.NotificationScreen
import com.xjtu.toolbox.platform.keyValueStore
import com.xjtu.toolbox.settings.SettingsStore
import com.xjtu.toolbox.yellowpage.YellowPageScreen
import com.xjtu.toolbox.yellowpage.YellowPageSource

class MobileFaculty(val source: FacultySource, val photo: @Composable (FacultyMember, Modifier) -> Unit)

/** Both phone hosts supply lazy sources. Only the visible destination acquires its dependencies. */
enum class MobileCampusPage(val route: AppRoute) {
    ROOMS(AppRoute.EmptyRoom), NOTICES(AppRoute.Notification), BUS(AppRoute.CampusBus),
    DIRECTORY(AppRoute.YellowPage), FACULTY(AppRoute.Faculty);

    companion object {
        val pages = entries.associateBy { it.route }
    }

    @Composable
    fun Content(
        onBack: () -> Unit,
        onNavigate: (AppRoute) -> Unit,
        onAskAgent: (AgentForward) -> Unit,
        accountType: AccountType?,
        rooms: @Composable () -> EmptyRoomSource,
        notices: @Composable () -> NoticeSource,
        bus: () -> BusSource,
        directory: @Composable () -> YellowPageSource,
        faculty: @Composable () -> MobileFaculty,
        demoOpenUrl: ((String) -> Unit)? = null,
        legacyRoomTipRead: () -> Boolean = { false },
    ) {
        when (this) {
            ROOMS -> {
                val settings = remember { SettingsStore() }
                val legacyRead = remember { legacyRoomTipRead() }
                EmptyRoomScreen(
                    source = rooms(), accountType = accountType, onBack = onBack,
                    showCdnTip = demoOpenUrl == null && !settings.hasReadEmptyRoomCdnTip && !legacyRead,
                    onCdnTipRead = { settings.hasReadEmptyRoomCdnTip = true },
                )
            }
            NOTICES -> NotificationScreen(
                source = notices(), onBack = onBack,
                onNavigate = { target ->
                    if (demoOpenUrl != null && target is AppRoute.Browser) {
                        target.url.takeIf { it.startsWith("https://") || it.startsWith("http://") }?.let(demoOpenUrl)
                    } else onNavigate(target)
                },
                preferences = remember(demoOpenUrl != null) {
                    if (demoOpenUrl != null) keyValueStore("notification_sources_demo") else null
                },
                onAskAgent = onAskAgent,
            )
            BUS -> BusScreen(bus(), onBack)
            DIRECTORY -> YellowPageScreen(directory(), onBack)
            FACULTY -> {
                val directory = faculty()
                FacultyScreen(
                    source = directory.source, onBack = onBack,
                    onOpenUrl = { onNavigate(AppRoute.Browser(it)) }, photo = directory.photo,
                )
            }
        }
    }
}
