package com.xjtu.toolbox.home

import com.xjtu.toolbox.auth.AccountType
import com.xjtu.toolbox.nav.AppRoute
import kotlinx.datetime.LocalDate
import kotlin.test.Test
import kotlin.test.assertEquals

class MobileHomeEntryTest {
    @Test fun homeTilesAndLinksUseTheSameMobileActions() {
        val events = mutableListOf<String>()
        val routes = mutableListOf<AppRoute>()
        val entry = object : MobileHomeEntry(
            today = { LocalDate(2026, 12, 17) },
            demo = false,
            navigate = { routes.add(it) },
            courses = { events.add("courses") },
            profile = { events.add("profile") },
            settings = { events.add("settings") },
            dial = { events.add(it) },
        ) {
            override val audience = AccountType.UNDERGRADUATE
            override val weekNumber = 0
        }
        entry.onRoute(AppRoute.Schedule)
        entry.onOpenLink("app:schedule")
        entry.onProfile()
        entry.onOpenHomeSettings()
        entry.onOpenLink("tel:12345")
        entry.onOpenLink("app:not_an_app_route")
        entry.onOpenLink("app:library")
        entry.onOpenLink("https://example.org/guest")
        assertEquals(listOf("courses", "courses", "profile", "settings", "12345"), events)
        assertEquals(listOf<AppRoute>(AppRoute.Library, AppRoute.Browser("https://example.org/guest")), routes)
    }
}
