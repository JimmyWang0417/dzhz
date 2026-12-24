package com.xjtu.toolbox.data

import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class RecordCodecTest {
    private fun roundTrip(store: String, key: String, json: String): List<RecordPart> {
        assertTrue(RecordCodec.handlesStore(store))
        assertTrue(RecordCodec.handles(store, key))
        val rows = RecordCodec.split(store, key, json)
        assertEquals(rows.indices.toList(), rows.map { it.position })
        assertEquals(rows.size, rows.distinctBy { it.group to it.id }.size)
        assertTrue(rows.none { it.group == "raw" })
        assertEquals(Json.parseToJsonElement(json), Json.parseToJsonElement(RecordCodec.join(store, key, rows)))
        return rows
    }

    @Test fun arraysAndMapsHaveBusinessKeysEvenWhenDefaultsAreOmitted() {
        val cases = listOf(
            Triple("library_logdefault", "cards", """[{"date":"2026-01-01","seat":"10"}]""" to "2026-01-01||10"),
            Triple("self_todos_001", "data", """[{"id":"todo"}]""" to "todo"),
            Triple("feedback_demo", "tickets", """[{"id":"T1","category":"问题"}]""" to "T1"),
            Triple("feedback", "reply_cache", """{"T1":{"text":"ok"}}""" to "T1"),
            Triple("feedback", "public_qa", """[{"q":"谁","a":"我"}]""" to "谁"),
            Triple("agent_sessions_A", "index.json", """[{"id":"sess"}]""" to "sess"),
            Triple("lms_submit_log", "records", """{"123":{"title":"作业"}}""" to "123"),
            Triple("friend_timetables", "list_a_b", """[{"id":"f1","courses":[]}]""" to "f1"),
            Triple("lms_downloads", "records", """[{"uri":"content://dl/8"}]""" to "content://dl/8"),
            Triple("lms_due_A", "lms_due_items_v2", """[{"courseId":7,"activityId":2,"deadlineNotificationAt":42}]""" to "7|2|false"),
            Triple("lms_due_A", "lms_due_items", """[{"activityId":2}]""" to "0|2|false"),
            Triple("major_history_7", "records", """[{"at":9,"profession":"新"}]""" to "9"),
            Triple("agent_shares_001", "materials", """[{"id":101,"text":"摘录","updatedAt":1}]""" to "101"),
            Triple("agent_sharesv2_dC1h", "materials", """[{"id":102,"text":"摘录2","updatedAt":2}]""" to "102"),
        )
        for ((store, key, example) in cases) {
            assertEquals(example.second, roundTrip(store, key, example.first).single().id)
        }
        val marks = roundTrip("library_log_007", "marks", """[{"at":1},{"at":1},{"at":4}]""")
        assertEquals(listOf(1L, 1L, 4L), marks.map { it.timestamp })
        roundTrip("friend_timetables", "listdefault", "[]")
        roundTrip("feedback", "reply_cache", "{}")
        roundTrip("feedback", "reply_cache", """{"#0:a":1,"a":2}""")
        roundTrip("feedback", "tickets", """[{"id":"a"},{"id":"a"},{"id":"#1:a"}]""")
    }

    @Test fun calendarSyncScalarStringsRoundTripThroughRoomCodec() {
        val store = "calendar_sync_MjAyNjAwMDE"
        val uuid = "550e8400-e29b-41d4-a716-446655440000"
        assertTrue(RecordCodec.handlesStore(store))
        assertTrue(RecordCodec.handles(store, "namespace"))
        assertTrue(RecordCodec.handles(store, "event:2026-2027-1:1:100:1"))
        val parts = RecordCodec.split(store, "namespace", uuid)
        assertEquals("str", parts.single().group)
        assertEquals(uuid, RecordCodec.join(store, "namespace", parts))
        assertFalse(RecordCodec.handles(store, ""))
    }

    @Test fun attendanceKeepsShardMetadataAndUsesCompositeFallbackWhenSbhMissing() {
        val data = """{"records":[{"sbh":"A"},{"date":"d","startTime":2}],"sealed":true,"fullScanAt":7}"""
        for (type in listOf("ug", "pg")) {
            val rows = roundTrip("attendance_records_${type}_1", "2025-2026-1", data)
            assertEquals(listOf("A", "d|2||"), rows.filter { it.group == "records" }.map { it.id })
        }
        val v2Rows = roundTrip("attendance_records_ugv2_dC1h", "2026-2027-1", data)
        assertEquals(listOf("A", "d|2||"), v2Rows.filter { it.group == "records" }.map { it.id })
    }

    @Test fun inboxPreservesEmptyCategoriesAndUnknownFieldsAndSeparatesStatusChanges() {
        val data = """{"messages":[{"id":"k"}],"readAt":{"k":22},"todos":{"a":[{"id":"x"}],"b":[]},
            "ignored":["x"],"finished":[{"item":{"id":"z"}}],"importance":{"x":2},"swipe":{"left":"clear"},
            "meta":[],"raw":[1],"+":["abc"],"future":{"new":true}}"""
        val rows = roundTrip("inbox_A", "data", data)
        assertEquals("x", rows.single { it.group == "todos/a" }.id)
        assertEquals("z", rows.single { it.group == "finished" }.id)
        val changed = roundTrip("inbox_A", "data", data.replace("22", "33"))
        assertEquals(listOf("readAt"), (rows - changed.toSet()).map { it.group })
    }

    @Test fun hugeRecordsAndDamagedInputAreNotTruncated() {
        val longText = "😀中".repeat(120_000)
        val rows = roundTrip("feedback", "tickets", """[{"id":"A","content":"$longText"},{"id":"B"}]""")
        assertTrue(rows.any { it.group == "+" })
        assertTrue(rows.all { it.payload.length <= 65536 && !it.payload.last().isHighSurrogate() })
        for (raw in listOf("", "{", "null", "{}", "[\"$longText")) {
            val parts = RecordCodec.split("feedback", "tickets", raw)
            assertEquals(raw, RecordCodec.join("feedback", "tickets", parts))
        }
    }

    @Test fun unrelatedKeysRemainUntouched() {
        assertFalse(RecordCodec.handles("friend_timetables", "overlay_A"))
        assertFalse(RecordCodec.handles("feedback", "draft"))
        assertFalse(RecordCodec.handles("library_log_A", "other"))
        assertFalse(RecordCodec.handles("agent_sessions_A", "convo_1.json"))
        assertFalse(RecordCodec.handles("agent_shares_A", "other"))
        assertFalse(RecordCodec.handlesStore("inboxOther"))
        assertFalse(RecordCodec.handlesStore("feedback_backup"))
        assertFalse(RecordCodec.handlesStore("agent_sessions_A/../b"))
        assertFalse(RecordCodec.handlesStore("calendar_sync_../bad"))
    }
}
