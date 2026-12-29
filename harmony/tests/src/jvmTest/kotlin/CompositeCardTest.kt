package com.xjtu.toolbox.widget

import com.xjtu.toolbox.harmony.launcherRegistry
import com.xjtu.toolbox.harmony.stackForm
import com.xjtu.toolbox.schedule.CourseItem
import com.xjtu.toolbox.schedule.ScheduleDiff
import com.xjtu.toolbox.schedule.scheduleDiffStore
import com.xjtu.toolbox.account.AccountPreferences
import com.xjtu.toolbox.inbox.InboxItem
import com.xjtu.toolbox.library.LibrarySeatFact
import com.xjtu.toolbox.widget.smart.*
import kotlinx.serialization.json.*
import kotlin.test.*

class CompositeCardTest {
    @Test fun missingSnapshotsDoNotInventAttendanceOrBalance() {
        val empty = SmartFacts(600, 120_000L)
        assertEquals(empty, empty.withCachedStatus(null, null, null, false))
        assertEquals(empty, empty.withCachedStatus(0L, BalanceCard(todaySpend = 0f), null, false))
    }

    @Test fun cachedStatusUsesOnlyTheSuppliedClockAndCurrentAccount() {
        val facts = SmartFacts(600, 180_001L).withCachedStatus(
            60_001L, BalanceCard(0f, 2.5f, cacheTime = 1L), null, true,
        )
        assertEquals(2, facts.checkedAgoMin)
        assertEquals(60_001L, facts.lastCheckAtMs)
        assertEquals("08:01", facts.checkedAtClock)
        assertEquals("08:00", facts.balanceClock)
        assertEquals("¥0.00", facts.balance)
        assertEquals("¥2.50", facts.todaySpend)
        assertEquals("教务 · 新通知", facts.notice)
        assertEquals(SmartFacts(600, 180_001L), facts.withCachedStatus(null, null, null, false))
    }

    @Test fun legacyRegistryStoresOnlyInstanceAndType() {
        val id = "18446744073709551615"
        fun records() = launcherRegistry("registry:list").getValue("forms").jsonArray
            .map { it.jsonObject }.filter { it.text("formId") == id }
        try {
            assertFails { launcherRegistry("registry:add:../bad:BalanceCard") }
            assertFails { launcherRegistry("registry:add:$id:unknown") }
            repeat(2) { launcherRegistry("registry:add:$id:BalanceCard") }
            launcherRegistry("registry:remove:$id:TodoCard")
            val record = records().single()
            assertEquals(setOf("formId", "formName"), record.keys)
            assertEquals("BalanceCard", record.text("formName"))
        } finally {
            launcherRegistry("registry:remove:$id:BalanceCard")
        }
        assertTrue(records().isEmpty())
    }

    private fun show(id: String, action: String = "") = stackForm("StackCard:$id:$action") { name ->
        buildJsonObject { put("rendered", name) }
    }
    private fun JsonObject.text(key: String) = getValue(key).jsonPrimitive.content

    @Test fun orderAndDraftArePerInstance() {
        val a = "901"
        val b = "902"
        show(a, "removeForm")
        show(b, "removeForm")
        try {
            assertEquals("TwoDayCard", show(a).text("rendered"))
            assertFalse("rendered" in show(a, "edit"))
            assertFalse(show(a, "add:bus").getValue("choices").toString().contains("\"bus\""))
            show(a, "up:balance")
            assertEquals("schedule", show(a, "cancel").text("selected"))
            show(a, "edit")
            show(a, "up:balance")
            show(a, "remove:todo")
            assertEquals("BalanceCard", show(a, "save").text("rendered"))
            assertEquals("TwoDayCard", show(a, "next").text("rendered"))
            assertEquals("BalanceCard", show(a, "next").text("rendered"))
            assertEquals("TodoCard", show(b, "prev").text("rendered"))
            show(a, "removeForm")
            assertEquals("schedule", show(a).text("selected"))
        } finally {
            show(a, "removeForm")
            show(b, "removeForm")
        }
    }

    @Test fun validSelectionRetainsOnePage() {
        with(StackWidgetCard) {
            val one = decode("todo,unknown,todo")
            assertEquals(listOf(StackWidgetCard.TODO), one)
            assertEquals(one, edit(one, "remove", one.first()))
            assertEquals(StackWidgetCard.DEFAULT, decode(""))
            assertEquals(listOf(StackWidgetCard.BUS), decode("bus"))
            assertEquals(one, edit(one, "add", one.first()))
        }
        assertFails { show("../other") }
    }

    @Test fun ambiguousLegacyKeysAreNeverReadOrDeletedWhileAnotherOwnerIsPossible() {
        for (name in listOf("attendance_records_ug", "attendance_records_pg", "schedule_diff")) {
            val current = AccountPreferences.stores(name, "a-b")
            val legacy = name + "_a_b"
            assertFalse(legacy in current)
            assertEquals(current, AccountPreferences.cleanupStores(name, "a-b", null))
            assertEquals(current, AccountPreferences.cleanupStores(name, "a-b", listOf("a_b")))
            assertEquals(current + legacy, AccountPreferences.cleanupStores(name, "a-b", listOf("other")))
            assertEquals(listOf(name + "_abc"), AccountPreferences.cleanupStores(name, "abc", emptyList()))
        }
    }

    @Test fun changedRoomPublishesOnlyToItsOwnerAndUsesAccountCleanupKeys() {
        val a = "card-owner"
        val b = "card_owner"
        val original = CourseItem(courseName = "A", courseCode = "101", location = "R1",
            weekBits = "11", dayOfWeek = 1, startSection = 1, endSection = 2)
        val changed = original.copy(location = "R2")
        val first = scheduleDiffStore(a)
        val second = scheduleDiffStore(b)
        try {
            first.clear()
            second.clear()
            assertNull(ScheduleDiff.record(a, "term", listOf(original), "jwxt"))
            assertNull(ScheduleDiff.record(a, "term", listOf(changed), "other"))
            val message = assertNotNull(ScheduleDiff.record(a, "term", listOf(changed), "jwxt"))
            assertNull(ScheduleDiff.pendingForWidget(b))
            assertNull(ScheduleDiff.pendingForWidget(null))
            val facts = SmartFacts(600, scheduleDiff = ScheduleDiff.pendingForWidget(a))
            val block = SmartArbiter.card(facts).blocks.single { it.module == SmartModule.SCHEDULE_DIFF }
            assertEquals(message, block.title)
            val key = AccountPreferences.stores("schedule_diff", a).single()
            assertNotEquals(key, AccountPreferences.stores("schedule_diff", b).single())
            com.xjtu.toolbox.platform.keyValueStore(key).clear()
            assertNull(ScheduleDiff.pendingForWidget(a))
        } finally {
            first.clear()
            second.clear()
        }
    }

    @Test fun priorityUsesSameSharedArbiterForSeatAndDeadline() {
        val current = 1_800_000_000_000L
        val seat = LibrarySeatFact("A", "room", "已预约", listOf("入馆签到"), current)
        val facts = SmartFacts(600, current, library = seat, todos = listOf(
            InboxItem("id", "school", "source", "due", expiresAt = current + 3_600_000)))
        val blocks = SmartArbiter.card(facts).blocks
        assertEquals(SmartModule.TODO, blocks.first().module)
        assertEquals(SmartModule.LIBRARY, SmartArbiter.card(facts.copy(todos = emptyList())).blocks.first().module)
        assertEquals(SmartLayout.Form.COMPACT, SmartLayout.formOf(154))
        assertEquals(SmartLayout.Form.WIDE, SmartLayout.formOf(328))
    }
}
