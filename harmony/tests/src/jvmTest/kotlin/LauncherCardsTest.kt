package com.xjtu.toolbox.widget

import com.xjtu.toolbox.card.TodaySpendSummary
import com.xjtu.toolbox.inbox.InboxItem
import com.xjtu.toolbox.nav.AppRoute
import com.xjtu.toolbox.nav.todoCardRouteId
import kotlinx.datetime.LocalDate
import kotlin.test.*
import kotlin.time.Instant

class LauncherCardsTest {
    private val day = LocalDate(2026, 12, 31)
    private val tomorrow = LocalDate(2027, 1, 1)
    private val summary = TodaySpendSummary(19.0, 8.0, 11.0, 0.0)

    @Test fun midnightRetainsBalanceOnly() {
        val data = BalanceCard().refresh(12f, 123, day, summary)
        assertEquals(19f, data.todaySpend)
        assertEquals(BalanceCard(12f, cacheTime = 123), data.onDate(tomorrow))
        assertEquals("--", BalanceCard.money(data.onDate(tomorrow).todaySpend))
    }

    @Test fun unrelatedIntervalDoesNotOverwriteMeals() {
        val data = BalanceCard().refresh(12f, 123, day, summary).refresh(8f, 456, day, null)
        assertEquals(8f, data.balance)
        assertEquals(11f, data.lunch)
        assertEquals("11.0", BalanceCard.meal(data.lunch))
        assertEquals("8.00", BalanceCard.meal(data.breakfast))
        assertEquals("100", BalanceCard.meal(100f))
        assertEquals("--", BalanceCard.money(-1f))
    }

    @Test fun accountIsolationAndLateResults() {
        val a = BalanceCardStore("widget-a")
        val b = BalanceCardStore("widget_a")
        a.clear()
        b.clear()
        try {
            a.update(15f, 123, day, summary) { true }
            b.update(99f, 124, day, summary) { false }
            assertEquals(BalanceCard(), b.current(day))
            assertEquals(15f, BalanceCardStore("widget-a").current(day).balance)
            a.clear()
            assertEquals(BalanceCard(), a.current(day))
        } finally {
            a.clear()
            b.clear()
        }
    }

    @Test fun dueAtLocalNewYear() {
        val now = Instant.parse("2026-12-31T15:59:00Z").toEpochMilliseconds()
        assertEquals("", TodoCard.dueLabel(0, now))
        assertEquals("今天 23:59", TodoCard.dueLabel(now, now))
        assertEquals("明天 00:00", TodoCard.dueLabel(now + 60000, now))
        assertEquals("1/2", TodoCard.dueLabel(now + 86460000, now))
    }

    @Test fun expiredReferenceFallsBackToInbox() {
        val item = InboxItem("task", "test", "课程", "课程", "作业", route = AppRoute.CampusCard.id,
            course = "数学", colorArgb = 42)
        assertEquals("作业", TodoCard.itemTitle(item))
        assertEquals(9, TodoCard.accent(item) { 9 })
        assertEquals(42, TodoCard.accent(item.copy(course = null)) { 9 })
        assertEquals(AppRoute.CampusCard.id, item.todoCardRouteId())
        assertEquals(AppRoute.Inbox.id, null.todoCardRouteId())
    }
}
