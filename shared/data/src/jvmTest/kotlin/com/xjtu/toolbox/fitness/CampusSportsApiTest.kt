package com.xjtu.toolbox.fitness

import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.*
import org.junit.Test
import kotlin.test.*

class CampusSportsApiTest {
    private data class Call(val path: String, val fields: Map<String, Any>, val legacy: Boolean, val write: Boolean)
    private class Fixture : CampusSportsTransport {
        val calls = mutableListOf<Call>()
        var buttonCode = "221"
        var currentTerm = "term"
        var failWrite = false
        var courseResponse: String? = null

        override suspend fun request(path: String, fields: Map<String, Any>, legacy: Boolean, write: Boolean): JsonElement {
            calls += Call(path, fields, legacy, write)
            if (write && failWrite) throw SportsWriteUncertainException(java.io.IOException("timeout"))
            val data = when (path) {
                "WpCourse/studentCourseHome" -> """{"all_term":[{"id":"$currentTerm","name":"当前学期"},{"id":"past","name":"历史学期"}]}"""
                "WpCourse/myCourse", "WpCourse/listCourse", "WpCourse/myFavoriteCourse" ->
                    """[{"course_id":"course","course_name":"篮球","course_teacher":"教师","course_time":"周二","course_address":"篮球场"}]"""
                "WpCourse/courseDetail" -> courseResponse ?: """{"course_id":"course","course_name":"篮球","pass_code":"secret",
                    "favorite":0,"is_choose_course":0,"button_info":{"code":"$buttonCode","name":"加入课程","desc":"确认加入","is_request":1}}"""
                "WpCourse/taskCourse", "WpCourse/addFavorite" -> "{}"
                "WpCourse/getStudentGymScore" -> """{"data":{"total_score":0},"detail":[{"name":"平时","original_score":10,"weight":20,"score":2}]}"""
                "extracurricular_activity/getTermList" -> """[{"id":"score-term","name":"成绩学期"}]"""
                "extracurricular_activity/getTermScoreDetails" -> """[{"month":"2026年11月","list":[{"day":"28日","run_type":1,"desc":"有效","val":"${if (fields["type"] == "0") 2 else 1}次"}]}]"""
                "extracurricular_activity/getTermScore" -> """{"score":"免跑","total_score_num":0,"activity_run_nm":0}"""
                "Run/recordDetailV270" -> """{"type":1,"record_status":0,"distance":2,"reason":"里程不足"}"""
                "Run2/beforeRunV260" -> """{"term_num":40,"total_num":2,"run_notes":["须知","<b>注意安全</b>"]}"""
                else -> error("Unexpected endpoint $path")
            }
            return Json.parseToJsonElement(data)
        }
        fun api() = CampusSportsApi(this)
        fun writes() = calls.filter { it.write }
    }
    @Test fun courseListsUseSchoolTypesAndSelectedTerm() = runBlocking {
        val f = Fixture()
        val api = f.api()
        assertEquals("篮球", api.courses("past", SportsCourseList.MINE).items.single().name)
        assertEquals("past", f.calls.last().fields["term_id"])
        api.courses("term", SportsCourseList.NEXT_TERM)
        assertEquals("2", f.calls.last().fields["course_type"])
        assertEquals("WpCourse/listCourse", f.calls.last().path)
        api.courses("", SportsCourseList.AVAILABLE)
        assertEquals("1", f.calls.last().fields["course_type"])
        assertEquals("term", f.calls.last().fields["term_id"])
        api.courses("term", SportsCourseList.FAVORITES)
        assertEquals("WpCourse/myFavoriteCourse", f.calls.last().path)
        assertTrue(f.writes().isEmpty())
    }

    @Test fun enrollmentChecksPasscodeAndWritesOnlyConfirmedSchoolCode() = runBlocking {
        val f = Fixture()
        val api = f.api()
        val detail = api.course("course", "term")
        assertTrue(detail.requiresPassCode)
        assertFailsWith<IllegalStateException> { api.courseAction(detail, SportsCourseAction.ENROLLMENT, "wrong") }
        assertTrue(f.writes().isEmpty())
        api.courseAction(detail, SportsCourseAction.ENROLLMENT, "secret")
        val call = f.writes().single()
        assertEquals("WpCourse/taskCourse", call.path)
        assertEquals(mapOf("course_id" to "course", "term_id" to "term", "card_id" to "0", "code" to "221"), call.fields)
        assertFalse(call.fields.containsKey("pass_code"))
    }

    @Test fun changedEnrollmentActionNeverTurnsIntoDifferentMutation() = runBlocking {
        val f = Fixture()
        val api = f.api()
        val detail = api.course("course", "term")
        f.buttonCode = "different-action"
        assertFailsWith<IllegalStateException> { api.courseAction(detail, SportsCourseAction.ENROLLMENT, "secret") }
        assertTrue(f.writes().isEmpty())
    }

    @Test fun historicalTermsAreReadOnlyEvenWhenSchoolReturnsActiveButton() = runBlocking {
        val f = Fixture()
        val api = f.api()
        val detail = api.course("course", "past")
        assertFalse(detail.canSubmit)
        assertFalse(detail.canFavorite)
        assertFailsWith<IllegalStateException> { api.courseAction(detail, SportsCourseAction.FAVORITE, "") }
        assertTrue(f.writes().isEmpty())
    }

    @Test fun missingButtonDoesNotInventEnrollmentAction() = runBlocking {
        val f = Fixture()
        f.courseResponse = """{"course_name":"篮球"}"""
        val detail = f.api().course("course", "term")
        assertFalse(detail.canSubmit)
        assertFalse(detail.canFavorite)
        assertTrue(detail.buttonCode.isEmpty())
    }

    @Test fun courseScoreReadsNestedTotalAndWeightedDetailsIncludingZero() = runBlocking {
        val page = Fixture().api().courseScore("course", "term")
        assertEquals(SportsField("总分", "0"), page.fields.first())
        assertEquals("平时", page.fields[1].label)
        assertContains(page.fields[1].value, "权重：20%")
    }

    @Test fun runUsesXjtuTermIdsAndCompleteABGroupsWithoutGenericRecordLogin() = runBlocking {
        val f = Fixture()
        val api = f.api()
        assertTrue(api.runTerms().single().current)
        assertEquals("score-term", api.runTerms().single().id)
        assertEquals("score-term", api.runTerms(records = true).single().id)
        val score = api.runScore("score-term")
        assertEquals("免跑", score.fields.first().value)
        assertFalse(score.fields.any { it.label == "有效里程（公里）" })
        assertTrue(f.calls.last().legacy)
        assertEquals("score-term", f.calls.last().fields["term_id"])
        val records = api.runRecords("score-term", 1)
        assertEquals(listOf(SportsRunKind.A, SportsRunKind.B), records.items.map { it.kind })
        assertEquals(listOf(2, 1), records.items.map { it.count })
        assertTrue(records.items.all { !it.detailAvailable && it.monthLabel == "2026年11月" })
        assertFalse(records.hasMore)
        assertTrue(api.runRecords("score-term", 2).items.isEmpty())
        val calls = f.calls.filter { it.path == "extracurricular_activity/getTermScoreDetails" }
        assertEquals(listOf("0", "3"), calls.map { it.fields["type"] })
        assertTrue(calls.all { it.legacy && it.fields["term_id"] == "score-term" &&
            it.fields["name"] == "有效次数" && "page" !in it.fields })
        assertFalse(f.calls.any { it.path.startsWith("WpRun/") })
        assertTrue(f.writes().isEmpty())
    }

    @Test fun scoreSeparatesAFromTheTotalBeforeWeightingB() = runBlocking<Unit> {
        val api = CampusSportsApi { _, _, _, _ ->
            Json.parseToJsonElement("""{"total_score_num":25,"activity_run_nm":10}""")
        }
        val counts = api.runScore("term").runCounts!!
        assertEquals(15, counts.normal)
        assertEquals(10, counts.b)
        assertEquals(20.0, counts.points)
        val incomplete = CampusSportsApi { _, _, _, _ -> Json.parseToJsonElement("""{"total_score_num":25}""") }
        assertNull(incomplete.runScore("term").runCounts)
    }

    @Test fun xjtuRecordRequestCarriesMetricAndDecodedGroupsPopulateWeeks() = runBlocking {
        val api = CampusSportsApi { path, fields, legacy, write ->
            assertEquals("extracurricular_activity/getTermScoreDetails", path)
            assertTrue(legacy)
            assertFalse(write)
            assertEquals("有效次数", fields["name"])
            assertEquals("autumn", fields["term_id"])
            Json.parseToJsonElement(if (fields["type"] == "0") {
                """[{"month":"2026年11月","list":[{"day":"30日 周一","run_type":1,"val":"<b>1</b> 次"}]}]"""
            } else {
                """[{"month":"12月","list":[{"day":"12-01 08:20","run_type":2,"val":"+1次"}]}]"""
            })
        }
        val records = api.runRecords("autumn", 1)
        val weeks = sportsRunWeeks(records.items, kotlinx.datetime.LocalDate(2026, 9, 21), SportsRunCounts(1, 1))
        assertTrue(weeks.complete)
        assertEquals(SportsRunWeek(11, 1, 1), weeks.weeks[10])
        assertEquals(setOf(11), weeks.observedWeeks)
    }

    @Test fun combinedCountAndDistanceRecordsPopulateTheCalendarAndResolveThisWeeksQuota() = runBlocking {
        val start = kotlinx.datetime.LocalDate(2026, 9, 14)
        val dates = (1..10).flatMap { week ->
            (1..3).map { day -> com.xjtu.toolbox.schedule.TermWeeks.dateOf(start, week, day) }
        } + listOf(kotlinx.datetime.LocalDate(2026, 11, 30), kotlinx.datetime.LocalDate(2026, 12, 1))
        val grouped = buildJsonArray {
            dates.groupBy { it.month.ordinal + 1 }.forEach { (month, days) ->
                add(buildJsonObject {
                    put("month", "2026年${month}月")
                    putJsonArray("list") {
                        days.forEach { date -> add(buildJsonObject {
                            put("day", "${date.month.ordinal + 1}月${date.day}日")
                            put("run_type", 1)
                            put("val", "1次/2.32公里")
                        }) }
                    }
                })
            }
        }
        val api = CampusSportsApi { _, fields, _, _ ->
            if (fields["type"] == "0") grouped else JsonArray(emptyList())
        }
        val records = api.runRecords("autumn", 1)
        assertEquals(32, records.items.size)
        assertTrue(records.items.all { it.count == 1 })
        val counts = SportsRunCounts(32, 0)
        val weeks = sportsRunWeeks(records.items, start, counts)
        assertTrue(weeks.complete)
        assertEquals(0, weeks.unparsedRecords)
        assertEquals(SportsRunWeek(12, 2, 0), weeks.weeks[11])
        val forecast = sportsRunForecast(start, kotlinx.datetime.LocalDate(2026, 12, 1), counts, 2)
        assertEquals(10, forecast.remainingMin)
        assertEquals(10, forecast.remainingMax)
        assertEquals(42.0, forecast.maximumPoints)
    }

    @Test fun runNotesAreReadableTextRatherThanJsonOrHtml() = runBlocking {
        val page = Fixture().api().runRules()
        assertEquals("须知\n注意安全", page.fields.first { it.label == "跑步须知" }.value)
    }

    @Test fun decoderSupportsArraysObjectsAndEncryptedDataButRejectsFailureAndMissingAcknowledgement() {
        assertEquals(0, decodeSportsResponse("""{"status":1,"data":[]}""").jsonArray.size)
        assertEquals("plan", decodeSportsResponse("""{"plan_id":"plan"}""").jsonObject.sportsText("plan_id"))
        val encrypted = FitnessProtocol.encryptPayload(mapOf("total_num" to 2))
        assertEquals("2", decodeSportsResponse("""{"status":1,"data":"$encrypted"}""").jsonObject.sportsText("total_num"))
        assertFailsWith<CampusSportsFailure> { decodeSportsResponse("""{"status":0,"info":"不在预约范围"}""") }
        assertFailsWith<SportsWriteUncertainException> { decodeSportsResponse("{}", requireAcknowledgement = true) }
        assertTrue(sportsAuthFailure("""{"status":101,"info":"登录过期"}"""))
        assertTrue(sportsAuthFailure(FitnessProtocol.encryptPayload(mapOf("status" to 101, "info" to "登录过期"))))
        assertFalse(sportsAuthFailure("""{"status":0,"info":"不在预约范围"}"""))
    }
}
