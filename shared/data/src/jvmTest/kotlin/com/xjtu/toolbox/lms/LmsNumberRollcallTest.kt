package com.xjtu.toolbox.lms

import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlin.test.*

class LmsNumberRollcallTest {
    private val target = LmsNumberRollcall(5, 31, 9)
    private val active = """{"course_id":5,"id":31,"status":"in_progress","type":"number_rollcall",
        "student_rollcalls":[{"student_id":10,"status":"on_call_fine"},{"student_id":9,"status":"absent"}]}"""

    @Test fun onlyPendingNumberRowsOfferAForm() {
        val rows = Json.parseToJsonElement("""{"rollcalls":[
            {"rollcall_id":31,"rollcall_status":"in_progress","is_number":true,"status":"absent"},
            {"rollcall_id":32,"rollcall_status":"in_progress","source":"qr","status":"absent"},
            {"rollcall_id":33,"rollcall_status":"in_progress","source":"number","status":"on_call_fine"},
            {"rollcall_id":34,"rollcall_status":"finished","source":"number","status":"absent"},
            {"rollcall_id":35,"rollcall_status":"in_progress","source":"number","is_expired":true,"status":"absent"}
        ]}""")
        val items = parseClassroomItems(rows, 5, rollcalls = true, studentId = 9)
        assertEquals(listOf(target), items.mapNotNull { it.numberRollcall })
    }

    @Test fun confirmationChecksTheCurrentStudentAndPreservesLeadingZeros() = runBlocking {
        var sent = 0
        val api = LmsClassroomApi(
            get = {
                assertEquals("api/rollcall/31", it)
                Json.parseToJsonElement(active)
            },
            userId = { 9 },
            putAnswer = { id, body ->
                sent++
                assertEquals(31, id)
                assertEquals(Json.parseToJsonElement("""{"numberCode":"0123","deviceId":"fixture"}"""), Json.parseToJsonElement(body))
                200 to "{}"
            },
            deviceId = { "fixture" },
        )
        for (invalid in listOf("", "123", "1x23", "１２３４", "12345")) {
            assertFailsWith<IllegalArgumentException> { api.answerNumberRollcall(target, invalid) }
        }
        assertFailsWith<IllegalArgumentException> { api.answerNumberRollcall(target.copy(studentId = 10), "0123") }
        assertEquals(0, sent)
        assertEquals(LmsRollcallResult.SUCCESS, api.answerNumberRollcall(target, "0123"))
        assertEquals(1, sent)
    }

    @Test fun wrongOwnerExpiredNonNumberAndMissingStatusCannotWrite() = runBlocking {
        for (row in listOf(
            active.replace(":5,", ":4,"), active.replace(":31,", ":30,"), active.replace(":9,", ":8,"),
            active.replace("{", "{\"is_expired\":true,"),
            active.replace("in_progress", "finished"), active.replace("number_rollcall", "radar_rollcall"),
            active.replace("absent", "on_call_fine"), active.replace("absent", "unknown"), "{}",
        )) {
            val api = LmsClassroomApi({ Json.parseToJsonElement(row) }, { 9 }, { _, _ -> fail("不应提交") }, { fail("不应创建设备标识") })
            assertNotEquals(LmsRollcallResult.SUCCESS, api.answerNumberRollcall(target, "0123"))
        }
    }

    @Test fun rejectedAndIndeterminateRepliesDoNotAutoRetry() = runBlocking {
        for ((reply, expected) in listOf(
            (400 to """{"error":"wrong_number_code"}""") to LmsRollcallResult.WRONG_CODE,
            (400 to """{"error":"rollcall_device_already_in_use"}""") to LmsRollcallResult.DEVICE_IN_USE,
            (404 to "") to LmsRollcallResult.EXPIRED,
            (403 to "") to LmsRollcallResult.UNKNOWN,
            (500 to """{"error":"wrong_number_code"}""") to LmsRollcallResult.UNKNOWN,
            (400 to "<html>wrong_number_code</html>") to LmsRollcallResult.UNKNOWN,
            (400 to """{"message":"wrong_number_code"}""") to LmsRollcallResult.UNKNOWN,
            (400 to """{"error":"not_wrong_number_code"}""") to LmsRollcallResult.UNKNOWN,
            (200 to """{"error":"wrong_number_code"}""") to LmsRollcallResult.UNKNOWN,
            (200 to """{"code":403}""") to LmsRollcallResult.UNKNOWN,
            (200 to """{"code":"401","success":true}""") to LmsRollcallResult.UNKNOWN,
            (200 to """{"status":"failed"}""") to LmsRollcallResult.UNKNOWN,
            (200 to """{"success":true}""") to LmsRollcallResult.SUCCESS,
            (200 to "true") to LmsRollcallResult.SUCCESS,
            (200 to "") to LmsRollcallResult.SUCCESS,
            (200 to "<html>Login</html>") to LmsRollcallResult.UNKNOWN,
            (200 to """{"success":false}""") to LmsRollcallResult.UNKNOWN,
        )) {
            var sent = 0
            assertEquals(expected, sendRollcallAnswer(31, "0123", "fixture") { _, _ -> sent++; reply })
            assertEquals(1, sent)
        }
    }

    @Test fun writePathIsNotAnAllowedRead() {
        assertFalse(LmsPath.isReadPath("/api/rollcall/31/answer_number_rollcall"))
        assertTrue(LmsPath.isReadPath("/api/rollcall/31"))
        assertFalse(LmsPath.ANSWER_NUMBER_ROLLCALL.matches("/api/rollcall/31/answer_number_rollcall/other"))
    }
}
