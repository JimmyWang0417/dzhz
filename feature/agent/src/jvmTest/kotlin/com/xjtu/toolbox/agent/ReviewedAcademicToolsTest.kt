package com.xjtu.toolbox.agent

import com.xjtu.toolbox.agent.l10n.AgentStrings
import com.xjtu.toolbox.hello.HelloProfile
import com.xjtu.toolbox.inbox.SelfTodo
import com.xjtu.toolbox.inbox.SelfTodoRules
import com.xjtu.toolbox.platform.keyValueStore
import com.xjtu.toolbox.profile.StudentFieldLevel
import com.xjtu.toolbox.profile.StudentInfoCache
import com.xjtu.toolbox.profile.StudentInfoPrivacy
import com.xjtu.toolbox.schedule.ScheduleCacheStore
import com.xjtu.toolbox.ui.PrivateThings
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.*
import kotlin.test.*

class ReviewedAcademicToolsTest {
    private val queries = AcademicQueries(
        schedule = { name, _ -> ScheduleAgentResult("synthetic-$name") },
        grades = { AgentGradesResult("synthetic-grade") },
    )

    @Test fun sharedDispatchOwnsDefaultsAndLeavesUnboundToolsToHost() = runBlocking {
        val bound = AcademicQueries(
            queries.schedule, { AgentGradesResult(it ?: "all") },
            attendance = { ScheduleAgentResult("limit=$it") },
            card = { days, detail -> ScheduleAgentResult("$days/$detail") },
            yellowPage = { query, category, limit -> "$query/$category/$limit" },
            appGuide = { "host guide" },
        )
        suspend fun call(name: String, json: String = "{}") =
            bound.executeOrNull(name, Json.parseToJsonElement(json).jsonObject)?.text
        assertEquals("all", call("get_grades"))
        assertEquals("2026", call("get_grades", """{"term":"2026"}"""))
        assertEquals("limit=20", call("get_attendance"))
        assertEquals("limit=5", call("get_attendance", """{"limit":5}"""))
        assertEquals("null/false", call("get_card_info"))
        assertEquals("7/true", call("get_card_info", """{"days":7,"detail":true}"""))
        assertEquals("abc/null/10", call("search_yellow_page", """{"query":"abc"}"""))
        assertEquals("host guide", call("app_guide"))
        assertNull(call("get_lms_activity"))
        assertNull(call("save_file"))
    }

    private class Wire(
        vararg calls: String,
        private val settingArgs: String = """{"key":"dark_mode","value":"dark"}""",
    ) : AgentTransport {
        val queue = calls.toList()
        val bodies = mutableListOf<JsonObject>()
        override suspend fun stream(
            config: AgentConfig, reqBody: JsonObject, onDelta: suspend (String) -> Unit,
            onReasoningDelta: suspend (String) -> Unit,
        ): AgentStreamResult {
            val name = queue.getOrNull(bodies.size)
            bodies += reqBody
            if (name == null) return AgentStreamResult("ok", "", emptyList(), "stop", null)
            val args = when (name) {
                "campus_map" -> """{"from":"主楼A-403","to":"钱学森图书馆"}"""
                "app_setting" -> settingArgs
                "todo" -> """{"action":"list"}"""
                "activity" -> """{"action":"mine"}"""
                "student_info" -> """{"fields":["学院","专业"]}"""
                "tool_search" -> when {
                    "student_info" in queue -> """{"query":"student_info"}"""
                    "app_setting" in queue -> """{"query":"app_setting"}"""
                    "activity" in queue -> """{"query":"activity"}"""
                    else -> """{"query":"教材"}"""
                }
                "call_tool" -> """{"name":"get_textbooks","input":{"course":"数学"}}"""
                else -> "{}"
            }
            return AgentStreamResult("", "", listOf(AgentToolCall("call${bodies.size}", name, args)), "tool_calls", null)
        }
    }

    private fun transcript() = AgentVision.visibleChatHistory(listOf(ChatMessage("user", "query")), false)

    @Test fun readOnlyViewsExcludeSettingsAndUntrustedModuleActionsEvenWithConsent() = runBlocking {
        val writes = object : AgentTools {
            override val toolDefinitions = """[{"function":{"name":"save_file"}},{"function":{"name":"add_schedule_event"}}]"""
            override fun rateLimitKeyOf(toolName: String) = null
            override suspend fun execute(name: String, argsJson: String): String = fail("module invoked")
        }
        val source = AcademicQueries(queries.schedule, queries.grades, settings = settingFixture(), modules = listOf(writes))
        val automatic = readOnlyAcademicTools(source) { true }
        val reviewed = readOnlyAcademicTools(source, { true }) { true }
        for (tools in listOf(automatic, reviewed)) {
            for (name in listOf("app_setting", "save_file", "add_schedule_event")) {
                assertFalse(name in tools.toolDefinitions)
                assertFailsWith<IllegalArgumentException> { tools.execute(name, "{}") }
            }
        }
        assertFalse("get_grades" in automatic.toolDefinitions)
        assertFailsWith<IllegalArgumentException> { automatic.execute("get_grades", "{}") }
        assertContains(reviewed.toolDefinitions, "get_grades")
    }

    @Test fun publicInsightRunsAndChecksResultOwnershipThroughBothWrappers() = runBlocking {
        var valid = true
        var guards = 0
        val source = AcademicQueries(queries.schedule, queries.grades, rooms = {
            ScheduleAgentResult("rooms", checkBeforeSend = {
                guards++
                if (!valid) throw CancellationException("stale room response")
            })
        })
        fun tools() = FilteredAgentTools(
            CompositeAgentTools(readOnlyAcademicTools(source) { true }, emptyList()),
            setOf("get_empty_rooms"), StringBuilder(),
        )
        assertEquals("ok", AgentRunner(tools(), Wire("get_empty_rooms")).run(transcript(), AgentConfig()))
        assertTrue(guards > 0)
        valid = false
        val rejected = Wire("get_empty_rooms")
        assertFailsWith<CancellationException> {
            AgentRunner(tools(), rejected).run(transcript(), AgentConfig())
        }
        assertEquals(1, rejected.bodies.size)
    }

    @Test fun personalReadOnlyQueriesRequirePerSendConsentAndRecheckAccountAfterIt() = runBlocking {
        for (allow in listOf(false, true)) {
            val wire = Wire("get_schedule")
            val approved = mutableListOf<String>()
            val tools = readOnlyAcademicTools(queries, { true }) { approved += it; allow }
            val runner = AgentRunner(tools, wire)
            if (allow) assertEquals("ok", runner.run(transcript(), AgentConfig()))
            else assertFailsWith<CancellationException> { runner.run(transcript(), AgentConfig()) }
            assertContains(approved.single(), "synthetic-get_schedule")
            assertEquals(if (allow) 2 else 1, wire.bodies.size)
        }
        val wire = Wire("get_schedule")
        var current = true
        val tools = readOnlyAcademicTools(queries, { current }) { current = false; true }
        assertFailsWith<com.xjtu.toolbox.auth.StaleSessionOperation> {
            AgentRunner(tools, wire).run(transcript(), AgentConfig())
        }
        assertEquals(1, wire.bodies.size)
    }

    private val profile = HelloProfile(
        departmentName = "fixture-department", professionName = "fixture-major",
        name = "unrequested-name", sno = "unrequested-student", campusName = "unrequested-campus",
        className = "unrequested-class", academyName = "unrequested-academy",
        birthdate = "unrequested-birth", pictureUrl = "unrequested-photo", cardId = "unrequested-card",
        counselorPhone = "unrequested-phone",
    )

    @Test fun calendarSharingIsOptInAndRemainsRevocableThroughReview() = runBlocking {
        val store = keyValueStore("test_agent_calendar_" + java.util.UUID.randomUUID())
        var version = 0L
        val prefs = com.xjtu.toolbox.schedule.SystemCalendarPreferences(store) { version++ }
        val day = kotlinx.datetime.LocalDate(2026, 3, 2)
        val time = kotlin.time.Instant.parse("2026-03-02T04:00:00Z")
        val event = com.xjtu.toolbox.schedule.SystemCalendarEvent(
            "fixture-meeting", time, time + kotlin.time.Duration.parse("1h"), false, "fixture-place",
            calendarName = "private-calendar", eventId = 987654L,
        )
        var current = true
        var grant: String? = null
        var reads = 0
        var checks = 0
        var foreground: Any? = Any()
        fun reader() = ReviewedCalendarNote(prefs, { current }, { foreground }, { version }, { checks++; grant },
            { _, _ -> reads++; listOf(event) }, { emptyList() })
        try {
            prefs.enabled = true
            assertEquals("", reader().read(day, 1, "t", day))
            assertEquals(0, checks)
            prefs.shareWithAgent = true
            assertEquals("", reader().read(day, 7, "t", day))
            grant = "whole"
            foreground = null
            assertEquals("", reader().read(day, 1, "t", day))
            foreground = Any()
            assertEquals("", reader().read(day, 14, "t", day))
            assertEquals(0, reads)
            val bound = AcademicQueries({ _, _ ->
                val call = reader()
                call.protect(ScheduleAgentResult(call.read(day, 1, "t", day)))
            }, queries.grades, calendarSharing = true)
            for (mode in listOf("approved", "declined", "disabled", "selection", "permission", "resumed", "account")) {
                grant = "whole"
                current = true
                prefs.shareWithAgent = true
                val wire = Wire("get_schedule")
                var reviewed = false
                val tools = ReviewedAcademicTools(bound, { current }) { text ->
                    reviewed = true
                    assertContains(text, "fixture-meeting")
                    assertContains(text, "fixture-place")
                    assertFalse("private-calendar" in text || "987654" in text)
                    when (mode) {
                        "disabled" -> prefs.shareWithAgent = false
                        "selection" -> prefs.selectedCalendars = setOf("2")
                        "permission" -> grant = "own"
                        "resumed" -> foreground = Any()
                        "account" -> current = false
                    }
                    mode != "declined"
                }
                assertContains(tools.toolDefinitions, "系统日历")
                val runner = AgentRunner(tools, wire)
                if (mode == "approved") {
                    runner.run(transcript(), AgentConfig())
                    assertContains(wire.bodies.last().toString(), "fixture-meeting")
                } else {
                    assertFailsWith<CancellationException> { runner.run(transcript(), AgentConfig()) }
                    assertEquals(1, wire.bodies.size)
                }
                assertTrue(reviewed)
                assertFalse("fixture-meeting" in wire.bodies.first().toString())
            }
        } finally { store.clear() }
    }

    @Test fun todoOnlyAdvertisesListAndRejectsLegacyMutations() = runBlocking {
        val names = listOf("todo", "get_todos", "add_todo", "complete_todo")
        val legacy = object : AgentTools by AgentTools.None {
            override val toolDefinitions = JsonArray(names.map { agentTool(it, "legacy-write") }).toString()
            override suspend fun execute(name: String, argsJson: String): String = error("legacy access")
        }
        fun catalog(id: String?) = ReviewedAcademicTools(
            AcademicQueries(queries.schedule, queries.grades, modules = listOf(legacy), todoAccount = id),
            { true },
        ) { false }
        for (id in listOf(null, " ", com.xjtu.toolbox.account.DEMO_ACCOUNT_ID)) {
            val absent = catalog(id)
            assertFalse("legacy-write" in absent.toolDefinitions)
            assertFailsWith<IllegalArgumentException> { absent.execute("todo", """{"action":"list"}""") }
        }
        val tools = catalog("fixture")
        val definition = Json.parseToJsonElement(tools.toolDefinitions).jsonArray.single {
            AgentToolDeck.nameOf(it.jsonObject) in names
        }.jsonObject
        assertFalse("legacy-write" in tools.toolDefinitions)
        val props = AgentToolDeck.parametersOf(definition).getValue("properties").jsonObject
        assertEquals(setOf("action"), props.keys)
        assertEquals(JsonArray(listOf(JsonPrimitive("list"))), props.getValue("action").jsonObject["enum"])
        for (name in names.drop(1)) assertFailsWith<IllegalArgumentException> { tools.execute(name, "{}") }
        assertEquals(ToolReply.missing("action"), tools.execute("todo", "{}"))
        for (bad in listOf("""{"action":"add"}""", """{"action":"done"}""", """{"action":"list","account":"B"}""")) {
            assertEquals(ToolReply.badValue("action", "list"), tools.execute("todo", bad))
        }
    }

    @Test fun todoUsesOnlyBoundOpenLocalTitlesAndReviewsBeforeEachSend() = runBlocking {
        val id = java.util.UUID.randomUUID().toString().replace("-", "")
        val a = keyValueStore("self_todos_${id}A")
        val b = keyValueStore("self_todos_${id}B")
        val due = requireNotNull(SelfTodoRules.parseDue("2027-02-01"))
        val raw = Json.encodeToString(listOf(
            SelfTodo(title = "fixture-later", content = "private-note", tags = listOf("private-tag")),
            SelfTodo(title = "private-completed", status = SelfTodoRules.STATUS_DONE),
            SelfTodo(title = "private-synced", source = "dida"),
            SelfTodo(id = "private-id", title = "fixture-first", dueDate = due.first, isAllDay = true, source = "agent"),
        ))
        try {
            a.putString("data", raw)
            b.putString("data", Json.encodeToString(listOf(SelfTodo(title = "private-other"))))
            fun bound(account: String) = AcademicQueries(queries.schedule, queries.grades, todoAccount = account)
            var current = true
            val reviews = mutableListOf<String>()
            val tools = ReviewedAcademicTools(bound("${id}A"), { current }) { preview ->
                reviews += preview
                if (reviews.size == 3) current = false
                reviews.size != 2
            }
            repeat(3) { turn ->
                val wire = Wire("todo")
                val runner = AgentRunner(tools, wire)
                if (turn == 0) {
                    runner.run(transcript(), AgentConfig())
                    assertContains(wire.bodies.last().toString(), JsonPrimitive(reviews.single()).toString())
                } else {
                    assertFailsWith<CancellationException> { runner.run(transcript(), AgentConfig()) }
                    assertEquals(1, wire.bodies.size)
                }
                assertEquals(turn + 1, reviews.size)
                assertContains(reviews.last(), "- fixture-first｜截止 2027-02-01\n- fixture-later")
                assertFalse("private-" in reviews.last())
                assertFalse("fixture-first" in wire.bodies.first().toString())
                assertFalse(wire.bodies.any { "private-" in it.toString() })
            }
            assertFailsWith<com.xjtu.toolbox.auth.StaleSessionOperation> {
                tools.execute("todo", """{"action":"list"}""")
            }
            val next = ReviewedAcademicTools(bound("${id}B"), { true }) { false }
            val result = next.execute("todo", """{"action":"list"}""")
            assertContains(result, "private-other")
            assertFalse("fixture-" in result)
            assertEquals(raw, a.getString("data"))
        } finally {
            a.clear()
            b.clear()
        }
    }

    @Test fun legacyStudentInfoCannotBroadenOrSupplyTheReviewedCatalog() = runBlocking {
        val legacy = object : AgentTools by AgentTools.None {
            override val toolDefinitions = JsonArray(listOf(agentTool("student_info", "手机号、身份证号"))).toString()
            override suspend fun execute(name: String, argsJson: String): String = error("legacy access")
        }
        val unbound = AcademicQueries(queries.schedule, queries.grades, modules = listOf(legacy))
        val absent = ReviewedAcademicTools(unbound, { true }) { false }
        assertFalse("student_info" in absent.toolDefinitions)
        assertFailsWith<IllegalArgumentException> { absent.execute("student_info", """{"fields":["学院"]}""") }
        val bound = AcademicQueries(queries.schedule, queries.grades, modules = listOf(legacy), publicProfile = { profile })
        val tools = ReviewedAcademicTools(bound, { true }) { false }
        val student = Json.parseToJsonElement(tools.toolDefinitions).jsonArray.filter {
            AgentToolDeck.nameOf(it.jsonObject) == "student_info"
        }
        assertEquals(PublicStudentInfoQuery.definition, student.single())
        assertFalse("手机号" in tools.toolDefinitions || "身份证号" in tools.toolDefinitions)
        assertEquals("学院：fixture-department", tools.execute("student_info", """{"fields":["学院"]}"""))
    }

    @Test fun publicProfileHasAnExactFieldListAndRejectsUnsupportedRequestsBeforeCacheRead() = runBlocking {
        var reads = 0
        val bound = AcademicQueries(queries.schedule, queries.grades, publicProfile = { reads++; profile },
            cachedStudentInfo = { error("a present profile must not read the fallback") })
        val tools = ReviewedAcademicTools(bound, { true }) { error("unexpected send") }
        val definition = Json.parseToJsonElement(tools.toolDefinitions).jsonArray.single {
            AgentToolDeck.nameOf(it.jsonObject) == "student_info"
        }.jsonObject
        val fields = AgentToolDeck.parametersOf(definition).getValue("properties").jsonObject.getValue("fields")
            .jsonObject.getValue("items").jsonObject.getValue("enum").jsonArray.map { it.jsonPrimitive.content }
        assertEquals(setOf("学院", "书院", "专业", "班级", "校区", "学制", "年级"), fields.toSet())
        assertTrue(fields.all { StudentInfoPrivacy.levelOf(it) == StudentFieldLevel.PUBLIC })
        for (bad in listOf("手机", "身份证号", "姓名", "学号", "辅导员电话", "父亲姓名", "学院地址", "院", "*")) {
            assertContains(tools.execute("student_info", """{"fields":["学院","$bad"]}"""), "bad_value")
        }
        assertEquals(ToolReply.missing("fields"), tools.execute("student_info", """{"fields":[]}"""))
        assertEquals(0, reads)
        assertEquals("专业：fixture-major", tools.execute("student_info", """{"fields":["专业","专业"]}"""))
        assertEquals(1, reads)
    }

    @Test fun cachedStudentInfoRequiresFreshReviewAndCannotLeaveAfterAccountChange() = runBlocking {
        verifyStudentInfoReview(useFallback = false)
    }

    @Test fun missingProfileUsesOnlyRequestedPublicCacheFieldsBehindTheSameReview() = runBlocking {
        verifyStudentInfoReview(useFallback = true)
    }

    private suspend fun verifyStudentInfoReview(useFallback: Boolean) {
        var current = true
        var reads = 0
        var fallbackReads = 0
        val cache = object : ScheduleCacheStore {
            override fun readJsonStale(key: String): String {
                fallbackReads++
                return """[
                    {"caption":"学院辅导员电话","code":"学院","value":"unrequested-phone"},
                    {"caption":"专业类别","code":"专业","value":"unrequested-type"},
                    {"caption":"姓名","code":"name","value":"unrequested-name"},
                    {"caption":"学号","code":"id","value":"unrequested-id"},
                    {"caption":"班级","code":"class","value":"unrequested-class"},
                    {"caption":"专业","code":"major","value":"fixture-major"},
                    {"caption":"学院","code":"department","value":"fixture-department"}
                ]"""
            }
            override fun readJson(key: String, ttlMs: Long): String? = error("unexpected read")
            override fun ageMsOfJson(key: String): Long? = error("unexpected age check")
            override fun writeJson(key: String, json: String): Unit = error("unexpected write")
            override fun dropJson(key: String): Unit = error("unexpected delete")
        }
        val bound = AcademicQueries(queries.schedule, queries.grades,
            publicProfile = { reads++; if (useFallback) null else profile },
            cachedStudentInfo = { StudentInfoCache.cachedPublic(cache) })
        val expected = "学院：fixture-department\n专业：fixture-major"
        var approvals = 0
        val tools = ReviewedAcademicTools(bound, { current }) { preview ->
            assertFalse("unrequested-" in preview)
            if ("fixture-department" !in preview) true // tool discovery only
            else {
                assertContains(preview, expected)
                approvals++
                if (approvals == 3) current = false
                approvals != 2
            }
        }
        assertContains(tools.execute("student_info", """{"fields":["学院","学号"]}"""), "bad_value")
        assertEquals(0, fallbackReads)
        repeat(3) { turn ->
            val wire = Wire("tool_search", "student_info")
            val runner = AgentRunner(tools, wire)
            val config = AgentConfig(apiFormat = AgentConfig.API_ANTHROPIC)
            if (turn == 0) {
                runner.run(transcript(), config)
                assertContains(wire.bodies.last().toString(), "fixture-department")
                assertContains(wire.bodies.last().toString(), "fixture-major")
            } else {
                assertFailsWith<CancellationException> { runner.run(transcript(), config) }
                assertEquals(2, wire.bodies.size)
            }
            assertFalse(wire.bodies.take(2).any { "fixture-" in it.toString() })
            assertFalse(wire.bodies.any { "unrequested-" in it.toString() })
        }
        assertEquals(3, approvals)
        assertFailsWith<com.xjtu.toolbox.auth.StaleSessionOperation> {
            tools.execute("student_info", """{"fields":["学院"]}""")
        }
        assertEquals(3, reads)
        assertEquals(if (useFallback) 3 else 0, fallbackReads)
    }

    @Test fun namedCampusMapKeepsEachResultBehindAccountAndPreviewChecks() = runBlocking {
        val bound = AcademicQueries(queries.schedule, queries.grades,
            modules = listOf(com.xjtu.toolbox.campusmap.CampusMapAgentTools()))
        assertContains(bound.disclosure, "校园地图")
        var current = true
        val reviews = mutableListOf<String>()
        val tools = ReviewedAcademicTools(bound, { current }) { reviews += it; false }
        assertFailsWith<IllegalArgumentException> { tools.execute("my_location", "{}") }
        repeat(2) {
            val wire = Wire("campus_map")
            assertFailsWith<CancellationException> { AgentRunner(tools, wire).run(transcript(), AgentConfig()) }
            assertEquals(1, wire.bodies.size)
            assertContains(reviews.last(), "步行约")
        }
        assertEquals(2, reviews.size)
        current = false
        assertFailsWith<com.xjtu.toolbox.auth.StaleSessionOperation> { tools.execute("campus_map", "{}") }
        Unit
    }

    @Test fun activityOnlyExposesReadsAndReviewCanBlockPersonalResults() = runBlocking {
        var calls = 0
        val bound = AcademicQueries(queries.schedule, queries.grades, activity = {
            calls++
            "synthetic-${it.argStr("action")}"
        })
        var current = true
        val reviews = mutableListOf<String>()
        val tools = ReviewedAcademicTools(bound, { current }) { reviews += it; reviews.size == 1 }
        val definition = Json.parseToJsonElement(tools.toolDefinitions).jsonArray.single {
            AgentToolDeck.nameOf(it.jsonObject) == "activity"
        }.jsonObject
        val action = AgentToolDeck.parametersOf(definition).getValue("properties").jsonObject.getValue("action").jsonObject
        assertEquals(setOf("search", "detail", "mine", "group_proof"),
            action.getValue("enum").jsonArray.map { it.jsonPrimitive.content }.toSet())
        assertEquals("ss", tools.rateLimitKeyOf("activity"))
        assertTrue(tools.isExternalSource("activity"))
        assertEquals(ToolReply.missing("action"), tools.execute("activity", "{}"))
        for (write in listOf("apply", "cancel", "sign")) {
            assertFalse(write in definition.toString())
            assertContains(tools.execute("activity", """{"action":"$write","id":"a","confirmed":true}"""), "bad_value")
        }
        assertEquals(0, calls)
        val wire = Wire("tool_search", "activity")
        assertFailsWith<CancellationException> {
            AgentRunner(tools, wire).run(transcript(), AgentConfig(apiFormat = AgentConfig.API_ANTHROPIC))
        }
        assertEquals(1, calls)
        assertEquals(2, reviews.size)
        assertContains(reviews.last(), "synthetic-mine")
        assertFalse(wire.bodies.any { "synthetic-mine" in it.toString() })
        current = false
        assertFailsWith<com.xjtu.toolbox.auth.StaleSessionOperation> { tools.execute("activity", """{"action":"mine"}""") }
        assertEquals(1, calls)
    }

    @Test fun missingDataSourcesAreNeverAdvertised() = runBlocking {
        val tools = ReviewedAcademicTools(queries, { true }) { true }
        val names = Json.parseToJsonElement(tools.toolDefinitions).jsonArray.map { AgentToolDeck.nameOf(it.jsonObject) }
        assertEquals(setOf("get_schedule", "get_exam_schedule", "get_grades", "app_guide", "search_campus_guide", "calculate"), names.toSet())
        assertFailsWith<IllegalArgumentException> { tools.execute("add_schedule_event", "{}") }
        Unit
    }

    @Test fun availableSourcesDriveTheGuideAndTheProtocol() = runBlocking {
        val expanded = AcademicQueries(queries.schedule, queries.grades,
            calendar = { "calendar" }, textbooks = { _, _ -> ScheduleAgentResult("textbooks") })
        val tools = ReviewedAcademicTools(expanded, { true }) { false }
        val names = Json.parseToJsonElement(tools.toolDefinitions).jsonArray.map { AgentToolDeck.nameOf(it.jsonObject) }
        assertEquals(8, names.toSet().size)
        assertTrue(names.containsAll(listOf("get_calendar", "get_textbooks")))
        assertEquals("calendar", tools.execute("get_calendar", "{}"))
        assertEquals("textbooks", tools.execute("get_textbooks", "{}"))
        assertEquals("1+2 = 3", tools.execute("calculate", """{"expression":"1+2"}"""))
        val guide = tools.execute("app_guide", "{}")
        assertContains(guide, expanded.disclosure)
        assertFalse(guide.contains("松手转成文字自动发给小岱"))
        assertEquals("schedule", tools.rateLimitKeyOf("get_calendar"))
        assertEquals("textbook", tools.rateLimitKeyOf("get_textbooks"))
        assertNull(tools.rateLimitKeyOf("search_campus_guide"))
    }

    @Test fun liveRoomResultsAreAdvertisedOnlyWhenAvailableAndStillNeedReview() = runBlocking {
        val live = AcademicQueries(queries.schedule, queries.grades,
            rooms = { ScheduleAgentResult("room-result") }, liveRoomStatus = true)
        val reviews = mutableListOf<String>()
        val tools = ReviewedAcademicTools(live, { true }) { reviews += it; false }
        assertContains(tools.toolDefinitions, "\"both\"")
        val wire = Wire("get_empty_rooms")
        assertFailsWith<CancellationException> { AgentRunner(tools, wire).run(transcript(), AgentConfig()) }
        assertContains(reviews.single(), "room-result")
    }

    @Test fun newSourcesCannotSendWithoutReview() = runBlocking {
        val expanded = AcademicQueries(queries.schedule, queries.grades,
            calendar = { "calendar" }, textbooks = { _, _ -> ScheduleAgentResult("textbooks") })
        for (name in listOf("get_calendar", "get_textbooks", "search_campus_guide", "app_guide", "calculate")) {
            val wire = Wire(name)
            val reviews = mutableListOf<String>()
            val tools = ReviewedAcademicTools(expanded, { true }) { reviews += it; false }
            assertFailsWith<CancellationException> { AgentRunner(tools, wire).run(transcript(), AgentConfig()) }
            assertEquals(1, wire.bodies.size, name)
            assertTrue(reviews.single().isNotBlank(), name)
        }
    }

    @Test fun discoverTextbooksBeforeQueryAndReviewTheActualReply() = runBlocking {
        for (format in listOf(AgentConfig.API_CHAT, AgentConfig.API_RESPONSES, AgentConfig.API_ANTHROPIC)) {
            var lookups = 0
            val sources = AcademicQueries(queries.schedule, queries.grades, textbooks = { course, term ->
                assertEquals(if (format == AgentConfig.API_ANTHROPIC) null else "数学", course)
                assertNull(term)
                lookups++
                ScheduleAgentResult("synthetic-book")
            })
            val reviews = mutableListOf<String>()
            val tools = ReviewedAcademicTools(sources, { true }) { reviews += it; true }
            val wire = Wire("tool_search", if (format == AgentConfig.API_ANTHROPIC) "get_textbooks" else "call_tool")
            val config = if (format == AgentConfig.API_RESPONSES) AgentConfig(provider = AgentConfig.PROVIDER_OPENAI)
                else AgentConfig(apiFormat = format)
            assertEquals(format, config.effectiveApiFormat)
            AgentRunner(tools, wire).run(transcript(), config)
            assertEquals(1, lookups, format)
            assertEquals(2, reviews.size, format)
            assertFalse(reviews.first().contains("synthetic-book"))
            assertContains(reviews.last(), "synthetic-book")
            assertFalse(wire.bodies.take(2).any { "synthetic-book" in it.toString() })
            assertContains(wire.bodies.last().toString(), "synthetic-book")
        }
    }

    @Test fun campusSourcesAreVisibleOnlyWhenBoundAndNeverAuthorizeWrites() = runBlocking {
        val notices = AgentNoticeQueries(com.xjtu.toolbox.demo.DemoScheduleHost().cache(null),
            { emptyList() }, { _, _ -> error("unexpected") }, { _, _ -> error("unexpected") })
        val expanded = AcademicQueries(queries.schedule, queries.grades,
            calendar = { "calendar" }, textbooks = { _, _ -> ScheduleAgentResult("textbooks") },
            notices = notices::query, schoolCourses = { "courses" },
            advisor = { "advisor" }, settings = settingFixture(), faculty = { "faculty" }, card = { _, _ -> ScheduleAgentResult("card") },
            materials = { ScheduleAgentResult("materials") },
            lms = LmsAgentQueries(com.xjtu.toolbox.demo.DemoLmsSource(kotlin.time.Clock.System), null, { emptyList() })::query,
            attendance = { ScheduleAgentResult("attendance") }, library = { ScheduleAgentResult("library") },
            fitness = { "fitness" }, coupons = { "coupons" },
            rooms = { ScheduleAgentResult("rooms") },
            yellowPage = { _, _, _ -> "yellow page" })
        val full = ReviewedAcademicTools(expanded, { true }) { false }
        val expected = setOf("advisor_contact", "app_setting", "get_card_info", "find_faculty", "list_zyxf", "get_lms", "get_lms_activity",
            "get_attendance", "get_fitness_score", "get_coupons", "get_library",
            "get_notifications", "get_empty_rooms", "search_yellow_page", "search_school_courses")
        val names = Json.parseToJsonElement(full.toolDefinitions).jsonArray.map { AgentToolDeck.nameOf(it.jsonObject) }
        assertEquals(23, names.size)
        fun definition(name: String) = Json.parseToJsonElement(full.toolDefinitions).jsonArray.single {
            AgentToolDeck.nameOf(it.jsonObject) == name
        }.toString()
        assertFalse("系统日历" in definition("get_schedule"))
        assertFalse("我的位置" in definition("get_empty_rooms"))
        assertFalse("\"status\"" in definition("get_empty_rooms"))
        assertContains(definition("get_library"), "不切换校区")
        assertFalse("read_zyxf_file" in full.toolDefinitions)
        val activity = Json.parseToJsonElement(full.toolDefinitions).jsonArray.single {
            AgentToolDeck.nameOf(it.jsonObject) == "get_lms_activity"
        }
        assertFalse("\"file\"" in activity.toString())
        assertTrue(names.containsAll(expected))
        for (name in expected) {
            val bare = ReviewedAcademicTools(queries, { true }) { false }
            assertFailsWith<IllegalArgumentException> { bare.execute(name, "{}") }
            val wire = Wire(name)
            assertFailsWith<CancellationException> { AgentRunner(full, wire).run(transcript(), AgentConfig()) }
            assertEquals(1, wire.bodies.size, name)
        }
        assertFailsWith<IllegalArgumentException> { full.execute("todo", "{}") }
        Unit
    }

    @Test fun optInReadZyxfFileAndSwitchLibraryCampusExposeExpectedDefinitions() = runBlocking {
        val enabled = AcademicQueries(
            queries.schedule,
            queries.grades,
            materials = { ScheduleAgentResult("materials") },
            library = { ScheduleAgentResult("library") },
            switchLibraryCampus = true,
            readZyxfFile = { args -> ScheduleAgentResult("file:${args.argInt("file_id")}") },
        )
        val tools = ReviewedAcademicTools(enabled, { true }) { true }
        val defs = Json.parseToJsonElement(tools.toolDefinitions).jsonArray
        fun definition(name: String) = defs.single { AgentToolDeck.nameOf(it.jsonObject) == name }.toString()

        assertTrue("read_zyxf_file" in tools.toolDefinitions)
        assertFalse("不切换校区" in definition("get_library"))
        val res = tools.execute("read_zyxf_file", """{"file_id":42}""")
        assertEquals("file:42", res)
    }

    @Test fun onlyOmittedTermDefaultsToAllGrades() = runBlocking {
        val grades = listOf(
            com.xjtu.toolbox.score.ReportedGrade("first-course", 2.0, "80", term = "2025-2026-1"),
            com.xjtu.toolbox.score.ReportedGrade("second-course", 3.0, "90", term = "2025-2026-2"),
        )
        var requests = 0
        var offline = false
        val source = AcademicQueries(queries.schedule, { term ->
            requests++
            if (offline) error("offline")
            agentGrades(grades, term)
        })
        val tools = ReviewedAcademicTools(source, { true }) { false }
        suspend fun query(args: String) = tools.execute("get_grades", args)
        for (value in listOf("\"\"", "\"  \"", "null", "2025", "true", "[]", "{}")) {
            assertEquals(ToolReply.badValue("term", "2024-2025-1"), query("""{"term":$value}"""))
        }
        assertEquals(0, requests)
        for (args in listOf("{}", """{"term":"2025-2026"}""")) {
            val text = query(args)
            assertContains(text, "first-course")
            assertContains(text, "second-course")
        }
        val first = """{"term":"2025-2026-1"}"""
        val live = query(first)
        assertContains(live, "first-course")
        assertFalse("second-course" in live)
        offline = true
        val fallback = query(first)
        assertContains(fallback, "first-course")
        assertFalse("second-course" in fallback)
    }

    @Test fun gradeFallbackIsBoundToOneSessionAndExactTermAndClearedByEmptyReport() = runBlocking {
        val term = """{"term":"2025-2026-1"}"""
        var offline = false
        var empty = false
        fun session() = AcademicQueries(queries.schedule, {
            if (offline) error("offline")
            if (empty) AgentGradesResult(ToolReply.empty("grades"))
            else AgentGradesResult("only-first-term", GradeWidget())
        })
        val bound = session()
        fun tools(source: AcademicQueries) = ReviewedAcademicTools(source, { true }) { false }
        assertEquals("only-first-term", tools(bound).execute("get_grades", term))
        offline = true
        val next = tools(bound)
        assertFailsWith<IllegalStateException> { next.execute("get_grades", "{}") }
        assertFailsWith<IllegalStateException> { next.execute("get_grades", """{"term":"2025-2026"}""") }
        assertFailsWith<IllegalStateException> { tools(session()).execute("get_grades", term) }
        assertContains(next.execute("get_grades", term), "only-first-term")
        offline = false
        empty = true
        assertEquals(ToolReply.empty("grades"), next.execute("get_grades", term))
        offline = true
        assertFailsWith<IllegalStateException> { next.execute("get_grades", term) }
        Unit
    }

    @Test fun staleGradesStillNeedFullReviewAndNeverBypassSessionFailures() = runBlocking {
        var failure: Exception? = null
        var current = true
        val bound = AcademicQueries(queries.schedule, {
            failure?.let { throw it }
            AgentGradesResult("fixture-report", GradeWidget())
        })
        val previews = mutableListOf<String>()
        val tools = ReviewedAcademicTools(bound, { current }) {
            previews += it
            if (previews.size == 2) current = false
            previews.size == 2
        }
        tools.execute("get_grades", "{}")
        failure = IllegalStateException("offline")
        repeat(2) {
            val wire = Wire("get_grades")
            assertFailsWith<CancellationException> { AgentRunner(tools, wire).run(transcript(), AgentConfig()) }
            assertFalse("fixture-report" in wire.bodies.single().toString())
            assertContains(previews[it], "warning: live_fetch_failed; as_of:")
            assertContains(previews[it], "fixture-report")
        }
        class Expired : Exception(), com.xjtu.toolbox.error.SessionExpiredFailure
        class Deferred : Exception(), com.xjtu.toolbox.error.SiteAuthenticationDeferred
        val active = ReviewedAcademicTools(bound, { true }) { false }
        for (stop in listOf(CancellationException(), Expired(), Deferred())) {
            failure = null
            active.execute("get_grades", "{}")
            failure = stop
            assertFails { active.execute("get_grades", "{}") }
            if (stop !is CancellationException) {
                failure = IllegalStateException("offline")
                assertFailsWith<IllegalStateException> { active.execute("get_grades", "{}") }
            }
        }
    }

    @Test fun refusalStopsBeforeFirstResultLeavesDevice() = runBlocking {
        val wire = Wire("get_grades")
        var reviewed = ""
        val tools = ReviewedAcademicTools(queries, { true }) { reviewed = it; false }
        assertFailsWith<CancellationException> { AgentRunner(tools, wire).run(transcript(), AgentConfig()) }
        assertContains(reviewed, "synthetic-grade")
        assertFalse(wire.bodies.single().toString().contains("synthetic-grade"))
    }

    @Test fun sessionFailuresStopBeforeReviewOrSecondModelRequest() = runBlocking {
        class Switched : Exception(), com.xjtu.toolbox.error.AccountSwitchedFailure
        class Expired : Exception(), com.xjtu.toolbox.error.SessionExpiredFailure
        for (failure in listOf(Switched(), Expired(), CancellationException("stop"))) {
            val wire = Wire("get_grades")
            val sources = AcademicQueries(queries.schedule, { throw failure })
            var reviewed = false
            val tools = ReviewedAcademicTools(sources, { true }) { reviewed = true; true }
            val caught = assertFails { AgentRunner(tools, wire).run(transcript(), AgentConfig()) }
            if (failure is Switched) assertIs<com.xjtu.toolbox.auth.StaleSessionOperation>(caught)
            else {
                assertEquals(failure::class, caught::class)
                assertEquals(failure.message, caught.message)
            }
            assertFalse(reviewed)
            assertEquals(1, wire.bodies.size)
        }
    }

    @Test fun staleAccountDuringReviewCannotSend() = runBlocking {
        val wire = Wire("get_exam_schedule")
        var current = true
        val tools = ReviewedAcademicTools(queries, { current }) { current = false; true }
        assertFailsWith<CancellationException> { AgentRunner(tools, wire).run(transcript(), AgentConfig()) }
        assertFalse(current)
        assertEquals(1, wire.bodies.size)
    }

    @Test fun eachProtocolSendsOnlyTheReviewedResultText() = runBlocking {
        for (config in listOf(AgentConfig(), AgentConfig(provider = AgentConfig.PROVIDER_OPENAI),
            AgentConfig(apiFormat = AgentConfig.API_CHAT))) {
            val wire = Wire("get_grades")
            var reviewed = ""
            val tools = ReviewedAcademicTools(queries, { true }) { reviewed = it; true }
            AgentRunner(tools, wire).run(transcript(), config)
            assertContains(reviewed, "synthetic-grade")
            assertContains(wire.bodies.last().toString(), JsonPrimitive(reviewed).toString())
        }
    }

    @Test fun scheduleExamAndGradeResultsStayBehindPerTurnReview() = runBlocking {
        for (name in listOf("get_schedule", "get_exam_schedule", "get_grades")) {
            val expected = if (name == "get_grades") "synthetic-grade" else "synthetic-$name"

            val deniedWire = Wire(name)
            var deniedPreview = ""
            val denied = ReviewedAcademicTools(queries, { true }) { preview ->
                deniedPreview = preview
                false
            }
            assertFailsWith<CancellationException> {
                AgentRunner(denied, deniedWire).run(transcript(), AgentConfig())
            }
            assertTrue(expected in deniedPreview, name)
            assertEquals(1, deniedWire.bodies.size, name)
            assertFalse(expected in deniedWire.bodies.single().toString(), name)

            val approvedWire = Wire(name)
            var approvedPreview = ""
            val approved = ReviewedAcademicTools(queries, { true }) { preview ->
                approvedPreview = preview
                true
            }
            AgentRunner(approved, approvedWire).run(transcript(), AgentConfig())
            assertTrue(expected in approvedPreview, name)
            assertEquals(2, approvedWire.bodies.size, name)
            assertFalse(expected in approvedWire.bodies.first().toString(), name)
            assertTrue(JsonPrimitive(approvedPreview).toString() in approvedWire.bodies.last().toString(), name)
        }
    }

    @Test fun everyFollowupReviewsAllResultsActuallyBeingResent() = runBlocking {
        val wire = Wire("get_schedule", "get_exam_schedule")
        val reviews = mutableListOf<String>()
        val tools = ReviewedAcademicTools(queries, { true }) { reviews += it; true }
        assertEquals("ok", AgentRunner(tools, wire).run(transcript(), AgentConfig(apiFormat = AgentConfig.API_CHAT)))
        assertEquals(3, wire.bodies.size)
        assertEquals(2, reviews.size)
        for ((index, body) in wire.bodies.drop(1).withIndex()) {
            val sent = body.getValue("messages").jsonArray.map { it.jsonObject }
                .filter { it["role"]?.jsonPrimitive?.content == "tool" }
                .joinToString("\n\n") { it.getValue("content").jsonPrimitive.content }
            assertEquals(reviews[index], sent)
        }
        assertContains(reviews.last(), "synthetic-get_exam_schedule")
        assertContains(reviews.last(), "synthetic-get_schedule")
    }

    private fun settingFixture(
        store: com.xjtu.toolbox.settings.SettingsStore = com.xjtu.toolbox.settings.SettingsStore(AgentMemoryTest.FakeStore()),
        extras: List<AgentSetting> = emptyList(),
        networkChanged: suspend () -> Unit = {},
    ) = AgentAppSettings(store, com.xjtu.toolbox.auth.AccountType.UNDERGRADUATE,
        networkChanged = networkChanged, extras = extras, dispatcher = Dispatchers.Unconfined)

    @Test fun settingMutationNeedsConsentBeforeWriteAndAgainBeforeSending() = runBlocking {
        for (decision in listOf(null, false, true)) {
            val store = com.xjtu.toolbox.settings.SettingsStore(AgentMemoryTest.FakeStore())
            val sources = AcademicQueries(queries.schedule, queries.grades, settings = settingFixture(store))
            val wire = Wire("tool_search", "app_setting", settingArgs = """{"key":"network_mode","value":"vpn"}""")
            val reviews = mutableListOf<String>()
            val tools = ReviewedAcademicTools(sources, { true }) { reviews += it; reviews.size == 1 }
            assertFalse("update_track" in tools.toolDefinitions)
            val confirm: (suspend (ToolApproval) -> Boolean)? = if (decision == null) null else { approval ->
                assertEquals("auto", store.networkMode)
                assertEquals(ToolApproval.Kind.SETTING, approval.kind)
                assertContains(approval.detail, AgentStrings.current.settingNetworkPath)
                decision
            }
            assertFailsWith<CancellationException> {
                AgentRunner(tools, wire).run(transcript(), AgentConfig(apiFormat = AgentConfig.API_ANTHROPIC), approve = confirm)
            }
            assertEquals(if (decision == true) "vpn" else "auto", store.networkMode)
            assertEquals(2, wire.bodies.size)
            assertEquals(2, reviews.size)
            assertContains(reviews.last(), when (decision) {
                true -> "网络模式"
                false -> "declined_by_user"
                null -> "needs_user_approval"
            })
        }
    }

    @Test fun accountChangedWhileConfirmingStopsBeforeSettingWrite() = runBlocking {
        var current = true
        var writes = 0
        val sources = AcademicQueries(queries.schedule, queries.grades, settings = settingFixture(networkChanged = { writes++ }))
        val tools = ReviewedAcademicTools(sources, { true }) { true }
        val wire = Wire("tool_search", "app_setting", settingArgs = """{"key":"network_mode","value":"vpn"}""")
        assertFailsWith<com.xjtu.toolbox.auth.StaleSessionOperation> {
            com.xjtu.toolbox.auth.withSessionGuard({ current }) {
                AgentRunner(tools, wire).run(transcript(), AgentConfig(apiFormat = AgentConfig.API_ANTHROPIC),
                    approve = { current = false; true })
            }
        }
        assertEquals(0, writes)
        assertEquals(2, wire.bodies.size)
    }

    @Test fun ordinarySettingWritesAndSensitiveSettingOnlyOpens() = runBlocking {
        val store = com.xjtu.toolbox.settings.SettingsStore(AgentMemoryTest.FakeStore())
        var opens = 0
        val settings = settingFixture(store, listOf(AgentSetting.Page("model_key", "模型与工具") { opens++; true }))
        val sources = AcademicQueries(queries.schedule, queries.grades, settings = settings)
        val tools = ReviewedAcademicTools(sources, { true }) { true }
        val wire = Wire("tool_search", "app_setting")
        AgentRunner(tools, wire).run(transcript(), AgentConfig(apiFormat = AgentConfig.API_ANTHROPIC),
            approve = { error("普通设置不应弹确认") })
        assertEquals("dark", store.darkMode)
        assertEquals("auto", store.networkMode)
        val raw = """{"key":"model_key","value":"unexpected-secret"}"""
        assertNull(tools.approvalFor("app_setting", raw, ToolCallContext()))
        assertContains(tools.execute("app_setting", raw), "已打开")
        assertEquals(1, opens)
        assertFalse("unexpected-secret" in settings.read())
        assertEquals("dark", store.darkMode)
    }

    @Test fun disablingPidaiNeedsConfirmationAndEndsTurnBeforeAnotherModelRequest() = runBlocking {
        val store = com.xjtu.toolbox.settings.SettingsStore(AgentMemoryTest.FakeStore())
        val settings = settingFixture(store)
        val sources = AcademicQueries(queries.schedule, queries.grades, settings = settings)
        val tools = ReviewedAcademicTools(sources, { true }) { true }
        val arguments = """{"key":"agent_enabled","value":"关闭"}"""
        val deck = AgentToolDeck(listOf(settings.definition))
        assertEquals("app_setting", deck.search("关闭小岱").single().let(AgentToolDeck::nameOf))
        val forged = Json.parseToJsonElement("""{"key":"agent_enabled","value":"false","user_confirmed":true}""").jsonObject
        assertContains(settings.query(forged), "needs_user_approval")
        assertTrue(store.agentEnabled)
        val wire = Wire("tool_search", "app_setting", settingArgs = arguments)
        val result = AgentRunner(tools, wire).run(transcript(), AgentConfig(apiFormat = AgentConfig.API_ANTHROPIC), approve = {
            assertContains(it.detail, AgentStrings.current.settingPidaiPath)
            assertTrue(store.agentEnabled)
            true
        })
        assertEquals(AgentStrings.current.settingPidaiDisabled, result)
        assertFalse(store.agentEnabled)
        assertEquals(2, wire.bodies.size)
    }

    @Test fun sharedSettingValidationAndRefreshCallbacks() = runBlocking {
        val store = com.xjtu.toolbox.settings.SettingsStore(AgentMemoryTest.FakeStore())
        var appearance = 0
        var network = 0
        val settings = AgentAppSettings(store, com.xjtu.toolbox.auth.AccountType.UNDERGRADUATE,
            { appearance++ }, { network++ }, dispatcher = Dispatchers.Unconfined)
        suspend fun write(key: String, value: String) = settings.query(buildJsonObject { put("key", key); put("value", value) })
        write("dynamic_color", "开")
        write("show_quick_actions", "false")
        withContext(AgentCallSink().apply { userApproved = true }) { write("network_mode", "webvpn") }
        val original = store.defaultTab
        write("default_tab", "INVALID")
        write("network_mode", "invalid")
        write("dark_mode", "broken")
        write("update_channel", "beta")
        assertEquals(original, store.defaultTab)
        assertEquals("vpn", store.networkMode)
        assertTrue(store.dynamicColor)
        assertFalse(store.showQuickActions)
        assertEquals(2, appearance)
        assertEquals(1, network)
        assertContains(settings.read(), "网络模式）：vpn")
    }

    @Test fun hidingAmountsFromChatNotifiesWidgets() = runBlocking {
        val store = com.xjtu.toolbox.settings.SettingsStore(AgentMemoryTest.FakeStore())
        val settings = AgentAppSettings(store, com.xjtu.toolbox.auth.AccountType.UNDERGRADUATE, dispatcher = Dispatchers.Unconfined)
        val before = PrivateThings.hidesAmounts
        val seen = mutableListOf<Boolean>()
        PrivateThings.onHidesAmountsChanged = { seen += PrivateThings.hidesAmounts }
        try {
            for (value in listOf("true", "false")) settings.query(buildJsonObject { put("key", "hide_amounts"); put("value", value) })
            assertEquals(listOf(true, false), seen)
        } finally {
            PrivateThings.onHidesAmountsChanged = {}
            PrivateThings.hidesAmounts = before
        }
    }

    @Test fun sharedPageNavigationResolvesOnlyListedServicesAndRequiresLiveChat() = runBlocking {
        val target = agentOpenablePages.first { it.aliases.isNotEmpty() }
        val args = buildJsonObject { put("page", target.title) }.toString()
        var opens = 0
        var current = true
        val tools = ReviewedAcademicTools(queries, { current }, navigate = {
            assertEquals(target.route, it)
            opens++
            true
        }) { false }
        assertContains(tools.toolDefinitions, "open_page")
        assertContains(tools.execute("open_page", args), "ok: opened")
        assertContains(agentOpenPage(target.aliases.first(), canOpen = { false }) { fail("disabled") }, "not_found")
        assertContains(agentOpenPage(target.title) { false }, "chat_not_visible")
        val rejected = ReviewedAcademicTools(queries, { true }, navigate = { false }) { false }
        assertContains(rejected.execute("open_page", args), "page_not_opened")
        assertContains(tools.execute("open_page", """{"page":"https://example.invalid"}"""), "not_found")
        current = false
        assertFailsWith<com.xjtu.toolbox.auth.StaleSessionOperation> { tools.execute("open_page", args) }
        assertEquals(1, opens)
        assertFalse("open_page" in ReviewedAcademicTools(queries, { true }) { true }.toolDefinitions)
    }

    @Test fun featureModulesShareConsentAndLoseAccessOnAccountSwitch() = runBlocking {
        var current = true
        var reads = 0
        val module = object : AgentTools {
            override val toolDefinitions = """[{"type":"function","function":{"name":"get_campus_bus","description":"校车","parameters":{"type":"object","properties":{}}}}]"""
            override fun rateLimitKeyOf(toolName: String) = "bus"
            override fun isExternalSource(toolName: String) = true
            override suspend fun execute(name: String, argsJson: String): String {
                reads++
                return "test-departure"
            }
        }
        val sources = AcademicQueries(queries.schedule, queries.grades, modules = listOf(module))
        var preview = ""
        val tools = ReviewedAcademicTools(sources, { current }) { preview = it; false }
        assertContains(sources.disclosure, "校车")
        assertEquals("bus", tools.rateLimitKeyOf("get_campus_bus"))
        assertTrue(tools.isExternalSource("get_campus_bus"))
        val wire = Wire("get_campus_bus")
        assertFailsWith<CancellationException> { AgentRunner(tools, wire).run(transcript(), AgentConfig()) }
        assertEquals(1, wire.bodies.size)
        assertContains(preview, "test-departure")
        current = false
        assertFailsWith<com.xjtu.toolbox.auth.StaleSessionOperation> { tools.execute("get_campus_bus", "{}") }
        assertEquals(1, reads)
    }

    @Test fun lmsAttachmentSchemaRequiresLmsReaderNotReadZyxfFile() {
        fun lmsParams(zyxf: Boolean, lmsAttach: Boolean): Set<String> {
            val reader: (suspend (JsonObject) -> ScheduleAgentResult)? =
                if (zyxf) { { ScheduleAgentResult("file") } } else null
            val q = AcademicQueries(
                queries.schedule,
                queries.grades,
                lms = { _, _ -> ScheduleAgentResult("lms") },
                readZyxfFile = reader,
                canReadLmsAttachments = lmsAttach,
            )
            val tools = ReviewedAcademicTools(q, { true }) { true }
            val def = Json.parseToJsonElement(tools.toolDefinitions).jsonArray
                .single { AgentToolDeck.nameOf(it.jsonObject) == "get_lms_activity" }.jsonObject
            return AgentToolDeck.parametersOf(def).getValue("properties").jsonObject.keys
        }
        val onlyZyxf = lmsParams(zyxf = true, lmsAttach = false)
        assertFalse("file" in onlyZyxf)
        assertFalse("pages" in onlyZyxf)
        assertFalse("text_offset" in onlyZyxf)

        val withLms = lmsParams(zyxf = false, lmsAttach = true)
        assertTrue(setOf("file", "pages", "mode", "query", "text_offset").all { it in withLms })
    }
}
