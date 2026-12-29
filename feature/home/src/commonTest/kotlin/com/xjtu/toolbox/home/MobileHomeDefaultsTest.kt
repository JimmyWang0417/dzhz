package com.xjtu.toolbox.home

import com.xjtu.toolbox.auth.AccountType
import com.xjtu.toolbox.nav.AppRoute
import com.xjtu.toolbox.platform.keyValueStore
import com.xjtu.toolbox.settings.SettingsStore
import kotlinx.datetime.LocalDate
import kotlin.test.*

class MobileHomeDefaultsTest {
    private val storage = keyValueStore("mobile_home_defaults_test")
    private val preferences = SettingsStore(storage)
    private val layouts = HomeLayoutStore(storage)

    private fun host(type: AccountType) = object : MobileHomeHost({ LocalDate(2026, 9, 7) }, preferences) {
        override val audience = type
        override val weekNumber = 1
    }

    @BeforeTest fun reset() = storage.clear()

    @Test fun cleanInstallUsesApkQuickSlotsAndCatalogOrderForBothAudiences() {
        assertEquals(SettingsStore.HOME_LAYOUT_CARDS, preferences.homeLayout)
        assertTrue(preferences.showQuickActions)
        assertNull(preferences.pinnedQuickRoutes)
        val defaults = listOf(AppRoute.CampusCard, AppRoute.EmptyRoom, AppRoute.Notification)
        for (type in AccountType.entries) {
            val quick = host(type).quickRoutes
            // The fourth raw slot repeats CampusCard. The APK deduplicates after limiting.
            assertEquals<List<AppRoute>>(defaults, quick)
            val groups = layouts.load(type, quick).groups
            assertEquals(listOf("quick", "CLASS", "STUDY", "LIFE", "TOOL", "PLAY"), groups.map { it.id })
            assertEquals(defaults.map { it.id }, groups.first().tiles.map { it.faceKey })
            assertEquals(listOf(0f, 1f, 2f), groups.first().tiles.map { it.x })
            assertTrue(groups.first().tiles.all { it.y == 0f && it.w == 1f && it.h == 1f })
            assertEquals(listOf(AppRoute.Schedule.id, AppRoute.Lms().id, AppRoute.SchoolCourse.id, AppRoute.Attendance.id),
                groups[1].tiles.take(4).map { it.faceKey })
            assertEquals(listOf(AppRoute.Notification.id, AppRoute.CampusCard.id, AppRoute.PaymentCode.id),
                groups[3].tiles.take(3).map { it.faceKey })
            assertEquals(listOf("LIFE", "CLASS", "STUDY", "TOOL", "PLAY"),
                HomeCards.groups(type, emptyMap()).map { it.category.name })
            assertNull(layouts.saved)
        }
    }

    @Test fun widgetsUpgradePreservesPinsEmptySelectionsAndCustomizedGroups() {
        val type = AccountType.UNDERGRADUATE
        storage.putString("home_layout", "widgets")
        storage.putString("pinned_quick_routes", "${AppRoute.Agent.id}\nobsolete\n${AppRoute.PaymentCode.id}")
        assertEquals(SettingsStore.HOME_LAYOUT_CARDS, preferences.homeLayout)
        val pinned = host(type).quickRoutes
        assertEquals<List<AppRoute>>(listOf(AppRoute.Agent, AppRoute.PaymentCode), pinned)
        val defaults = layouts.load(type, pinned)
        val quick = defaults.groups.first().copy(title = "我的常用")
        val reordered = defaults.copy(groups = defaults.groups.drop(1).reversed() + quick)
        layouts.save(reordered)
        host(type).onQuickRoutesChange(emptyList())
        assertTrue(host(type).quickRoutes.isEmpty())
        val restored = HomeLayoutStore(storage).load(type, host(type).quickRoutes)
        assertEquals(reordered, restored)
        layouts.reset()
        assertTrue(layouts.load(type, host(type).quickRoutes).groups.first().tiles.isEmpty())
        preferences.homeLayout = SettingsStore.HOME_LAYOUT_CLASSIC
        assertEquals(SettingsStore.HOME_LAYOUT_CLASSIC, SettingsStore(storage).homeLayout)
    }
}
