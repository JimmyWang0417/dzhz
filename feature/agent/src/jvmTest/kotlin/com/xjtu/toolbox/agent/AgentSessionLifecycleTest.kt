package com.xjtu.toolbox.agent

import kotlin.test.*
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.cancel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

class AgentSessionLifecycleTest {
    @Test fun pendingConfigCannotFlushIntoAnotherAccountOrAReplacementSession() {
        var active = "a"
        var epoch = 1
        val host = object : AgentHost by AgentHost.None {
            override val accountId get() = active
            override fun captureSession(): () -> Boolean {
                val opened = epoch
                return { epoch == opened }
            }
        }
        val oldPanel = host.captureConfigOwner()
        assertTrue(oldPanel())
        active = "b"
        assertFalse(oldPanel())
        epoch++
        active = "a"
        assertFalse(oldPanel())
        assertTrue(host.captureConfigOwner()())
    }

    @Test fun panelRefreshesBothKeyFlagsOnlyForTheOriginalOwner() {
        var owner = "first"
        var switchOnSave = false
        var saves = 0
        var reads = 0
        val host = object : AgentHost by AgentHost.None {
            override val accountId get() = owner
            override fun saveConfig(config: AgentConfig) {
                saves++
                if (switchOnSave) owner = "second"
            }
            override fun loadConfig(): AgentConfig {
                reads++
                return AgentConfig(keyConfigured = true, searchKeyConfigured = true)
            }
        }
        val current = host.captureConfigOwner()
        val edit = AgentConfig(model = "fixture")
        assertEquals(edit.copy(keyConfigured = true, searchKeyConfigured = true), host.savePanelConfig(edit, current))
        switchOnSave = true
        assertNull(host.savePanelConfig(edit, current))
        assertNull(host.savePanelConfig(edit, current))
        assertEquals(2, saves)
        assertEquals(1, reads)
    }

    private val dispatcher = StandardTestDispatcher()
    private val writes = CoroutineScope(dispatcher)
    @BeforeTest fun setUp() = Dispatchers.setMain(dispatcher)
    @AfterTest fun tearDown() {
        writes.cancel()
        dispatcher.scheduler.runCurrent()
        Dispatchers.resetMain()
    }

    /** 删空会话、写盘都在后台队列里跑：等它落地。 */
    private fun awaitUntil(check: () -> Boolean) {
        val deadline = System.currentTimeMillis() + 3_000
        while (!check() && System.currentTimeMillis() < deadline) Thread.sleep(5)
    }

    @Test fun openingAndRepeatedlyStartingNewChatsDoesNotSaveEmptyConversations() {
        val store = Sessions()
        val vm = AgentViewModel(AgentHost.None, writes)
        vm.bind(store)
        repeat(10) { vm.newSession() }
        assertNull(vm.currentSessionId)
        assertTrue(vm.sessions.isEmpty())
        assertEquals(0, store.created)
        assertTrue(store.list().isEmpty())
    }

    @Test fun bindRemovesOldEmptyChatsAndPreservesTextImagesContextAndPushLog() {
        val store = Sessions()
        store.save("empty", StoredConversation(), "新对话")
        store.save("text", StoredConversation(messages = listOf(StoredMessage("user", "课程安排"))), "课程")
        store.save("image", StoredConversation(messages = listOf(StoredMessage("user", images = listOf("photo.jpg")))), "图片")
        store.save("context", StoredConversation(llmHistory = """[{"role":"user","content":"保留"}]"""), "历史")
        store.save(AgentPushFocus.SESSION_ID, StoredConversation(), AgentPushFocus.SESSION_TITLE)
        val vm = AgentViewModel(AgentHost.None, writes)
        vm.bind(store)
        // 只按索引里的 empty 标记清，不逐份读正文；列表里立刻就没有空会话
        assertEquals(setOf("text", "image", "context", AgentPushFocus.SESSION_ID), vm.sessions.map { it.id }.toSet())
        dispatcher.scheduler.advanceUntilIdle()
        assertEquals(setOf("text", "image", "context", AgentPushFocus.SESSION_ID), store.list().map { it.id }.toSet())
        assertEquals(0, store.created)
    }

    private fun conversations() = Sessions().apply {
        for (id in listOf("A", "B")) {
            save(id, StoredConversation(messages = listOf(StoredMessage("user", "question $id"))), id)
        }
    }

    @Test fun queuedDiskChangesAndDraftsDoNotSurviveAccountReplacement() {
        var account = "first"
        var generation = 0
        val host = object : AgentHost by AgentHost.None {
            override val accountId get() = account
            override fun captureSession(): () -> Boolean {
                val opened = generation
                return { opened == generation }
            }
        }
        val store = conversations()
        val vm = AgentViewModel(host, writes)
        vm.bind(store)
        vm.switchSession("A")
        vm.draft = "private draft"
        vm.renameSession("A", "queued title")
        vm.deleteSession("B")
        account = "second"
        generation++
        vm.sendMessage("stale send", AgentConfig(apiKey = "fixture"))
        assertFalse(vm.isLoading)
        vm.bind(store)
        assertNull(vm.draft)
        assertNull(vm.currentSessionId)
        assertTrue(vm.messages.isEmpty())
        dispatcher.scheduler.advanceUntilIdle()
        assertEquals(listOf("A", "B"), store.list().map { it.title })

        vm.renameSession("B", "stale second")
        generation += 2 // second → first → second before the next bind
        vm.bind(store)
        dispatcher.scheduler.advanceUntilIdle()
        assertEquals(listOf("A", "B"), vm.sessions.map { it.title })
    }

    @Test fun oldApprovalCannotResumeAfterLeavingAndReturningToTheSameAccount() {
        var account = "first"
        var generation = 0
        var calls = 0
        val host = object : AgentHost by AgentHost.None {
            override val accountId get() = account
            override fun captureSession(): () -> Boolean {
                val opened = generation
                return { opened == generation }
            }
            override val academicQueries = AcademicQueries(
                schedule = { _, _ -> error("unexpected") },
                grades = { AgentGradesResult("fixture result") },
            )
            override val visibleChatTransport = object : AgentTransport {
                override suspend fun stream(
                    config: AgentConfig, reqBody: JsonObject, onDelta: suspend (String) -> Unit,
                    onReasoningDelta: suspend (String) -> Unit,
                ): AgentStreamResult {
                    calls++
                    return AgentStreamResult("", "", listOf(AgentToolCall("g", "get_grades", "{}")), "tool_calls", null)
                }
            }
        }
        val store = Sessions()
        val vm = AgentViewModel(host, writes)
        fun preview(): ExternalToolRequest {
            vm.sendMessage("查成绩", AgentConfig(apiKey = "fixture"))
            awaitUntil { dispatcher.scheduler.advanceUntilIdle(); vm.externalToolRequest != null || !vm.isLoading }
            return assertNotNull(vm.externalToolRequest)
        }
        vm.bind(store)
        val first = preview()
        account = "second"
        generation++
        vm.bind(store)
        assertNull(vm.externalToolRequest)
        account = "first"
        generation++
        vm.bind(store)
        val next = preview()
        assertNotSame(first, next)
        vm.answerExternalTool(first, true)
        dispatcher.scheduler.advanceUntilIdle()
        assertSame(next, vm.externalToolRequest)
        assertEquals(2, calls)
        vm.answerExternalTool(next, false)
        awaitUntil { dispatcher.scheduler.advanceUntilIdle(); !vm.isLoading }
        assertEquals(2, calls)
    }

    @Test fun materialSendsOnlyTheConfirmedTextAndNewChatRestoresTheUnsentDraft() {
        val removed = mutableListOf<String>()
        val host = object : AgentHost by AgentHost.None {
            override fun deleteImageFiles(paths: List<String>) { removed.addAll(paths) }
        }
        val store = conversations()
        val vm = AgentViewModel(host, writes)
        vm.bind(store)
        val initial = vm.inputDraft
        val token = initial.callbackToken
        initial.text.value = "private draft"
        initial.attachments.value = listOf("photo")
        vm.draftImages = listOf("page")
        vm.draftContext = AgentDraftContext("source", "private context")
        vm.newMaterialSession()
        assertFalse(vm.inputDraft.hasContent())
        assertEquals(0, store.created)
        vm.sendMessage("confirmed", AgentConfig(apiKey = "fixture"), llmAnnex = AgentAnnex.SHARED_MATERIAL)
        assertEquals("confirmed", vm.messages.first().content)
        assertTrue(vm.messages.first().images.isEmpty())
        assertNull(vm.draftContext)
        assertEquals(1, store.created)
        vm.newSession()
        assertTrue(vm.messages.isEmpty())
        assertNull(vm.currentSessionId)
        assertNotSame(initial, vm.inputDraft)
        assertEquals(listOf("late"), initial.acceptImages(vm, token, listOf("late")))
        assertEquals("private draft", vm.inputDraft.text.value)
        assertEquals(listOf("photo"), vm.inputDraft.attachments.value)
        assertEquals(listOf("page"), vm.draftImages)
        assertEquals("private context", vm.draftContext?.snapshot)
        assertTrue(removed.isEmpty())
        assertEquals(1, store.created)
    }

    @Test fun anonymousDraftSurvivesHistoryAndRejectsReplacementWithoutDeletingOwnedFiles() {
        val vm = AgentViewModel(AgentHost.None, writes)
        val store = conversations()
        vm.bind(store)
        vm.inputDraft.attachments.value = listOf("photo")
        vm.switchSession("A")
        assertFalse(vm.inputDraft.hasContent())
        vm.inputDraft.text.value = "named draft"
        vm.newSession()
        var abandoned = 0
        val pending = AgentPendingPrompt.Pending("external", images = listOf("new"),
            draftOnly = true, abandon = { abandoned++ })
        assertTrue(vm.rejectDraftConflict(pending))
        assertEquals(1, abandoned)
        assertEquals(listOf("photo"), vm.inputDraft.attachments.value)
        assertTrue(vm.messages.isEmpty())
        vm.switchSession("A")
        assertEquals("named draft", vm.inputDraft.text.value)
        vm.newMaterialSession()
        assertFalse(vm.rejectDraftConflict(pending))
        assertEquals(1, abandoned)
        vm.newSession()
        assertEquals(listOf("photo"), vm.inputDraft.attachments.value)
        assertEquals(0, store.created)
    }

    @Test fun editingCannotReplaceAnotherConversationOrANewerMessage() {
        val store = conversations()
        val vm = AgentViewModel(AgentHost.None, writes)
        vm.bind(store)
        vm.switchSession("A")
        val original = vm.inputDraft
        original.text.value = "unsent edit"
        original.editing = vm.messages.single()
        assertTrue(original.canReplace(vm))
        vm.messages.add(ChatMessage("user", "another question"))
        assertFalse(original.canReplace(vm))
        vm.switchSession("B")
        assertFalse(original.canReplace(vm))
        assertEquals("", vm.inputDraft.text.value)
        assertNull(vm.inputDraft.editing)
        assertEquals("question B", vm.messages.single().content)
        vm.inputDraft.text.value = "draft B"
        vm.switchSession("A")
        assertEquals("unsent edit", vm.inputDraft.text.value)
        assertNull(vm.inputDraft.editing)
        assertNotSame(original, vm.inputDraft)
        vm.newSession()
        assertEquals("", vm.inputDraft.text.value)
        vm.switchSession("B")
        assertEquals("draft B", vm.inputDraft.text.value)
        assertEquals("question A", store.load("A")!!.messages.single().content)
        assertEquals("question B", store.load("B")!!.messages.single().content)
    }

    @Test fun latePhotosNeverAttachAfterSwitchOrSendAndDeletingReleasesUnsentFiles() {
        val removed = mutableListOf<String>()
        val host = object : AgentHost by AgentHost.None {
            override fun deleteImageFiles(paths: List<String>) { removed.addAll(paths) }
        }
        val vm = AgentViewModel(host, writes)
        vm.bind(conversations())
        vm.switchSession("A")
        val draft = vm.inputDraft
        val token = draft.callbackToken
        assertTrue(draft.acceptImages(vm, token, listOf("selected")).isEmpty())
        vm.draftImages = listOf("forwarded")
        vm.draftContext = AgentDraftContext("source", "private")
        vm.switchSession("B")
        assertNull(vm.draftContext)
        assertTrue(vm.draftImages.isEmpty())
        assertTrue(vm.inputDraft.attachments.value.isEmpty())
        host.deleteImageFiles(draft.acceptImages(vm, token, listOf("late")))
        vm.switchSession("A")
        host.deleteImageFiles(draft.acceptImages(vm, token, listOf("late again")))
        assertEquals(listOf("selected"), vm.inputDraft.attachments.value)
        assertEquals(listOf("forwarded"), vm.draftImages)
        assertEquals("private", vm.draftContext?.snapshot)
        val active = vm.inputDraft
        val beforeSend = active.callbackToken
        active.invalidateCallbacks()
        host.deleteImageFiles(active.acceptImages(vm, beforeSend, listOf("after send")))
        assertEquals(listOf("late", "late again", "after send"), removed)
        vm.switchSession("B")
        vm.deleteSession("A")
        assertEquals(listOf("forwarded", "selected"), removed.takeLast(2))
        vm.newSession()
        vm.inputDraft.attachments.value = listOf("anonymous")
        vm.newSession()
        assertEquals("anonymous", removed.last())
        assertTrue(vm.inputDraft.attachments.value.isEmpty())
    }

    @Test fun visibleTransportNeverReceivesPrivateContextOrAutomaticContinuation() {
        val requests = mutableListOf<JsonObject>()
        val host = object : AgentHost by AgentHost.None {
            override fun transport(): AgentTransport = error("unexpected background request")
            override val visibleChatTransport = object : AgentTransport {
                override val allowAutomaticContinuation = false
                override suspend fun stream(
                    config: AgentConfig, reqBody: JsonObject, onDelta: suspend (String) -> Unit,
                    onReasoningDelta: suspend (String) -> Unit,
                ): AgentStreamResult {
                    requests.add(reqBody)
                    onDelta("partial")
                    return AgentStreamResult("partial", "", emptyList(), "length", 5L)
                }
            }
        }
        val vm = AgentViewModel(host, writes)
        vm.bind(Sessions())
        val config = AgentConfig(apiKey = "fixture", persona = "privatePersona")
        fun settle() {
            awaitUntil {
                dispatcher.scheduler.advanceUntilIdle()
                !vm.isLoading
            }
            assertFalse(vm.isLoading)
            assertNull(vm.errorMessage)
        }
        vm.sendMessage("visible question", config, llmAnnex = "privateAnnex", contextLabel = "onlyLocal")
        settle()
        assertTrue("visible question" in requests.single().toString())
        assertTrue("长度上限" in vm.messages.last().content)
        vm.replaceLastUserAndSend("edited question", config)
        settle()
        assertEquals(2, requests.size)
        assertTrue("edited question" in requests.last().toString())
        assertFalse("visible question" in requests.last().toString())
        for (request in requests) {
            for (hidden in listOf("privatePersona", "privateAnnex", "onlyLocal", "fixture", "tools", "system")) {
                assertFalse(hidden in request.toString(), hidden)
            }
        }
    }

    @Test fun firstMessageCanOpenAPageAndDetachedScreenCannotRetargetAnInFlightReply() {
        for (replace in listOf(false, true)) {
            val target = agentOpenablePages.first()
            var opens = 0
            var replaceScreen: () -> Unit = {}
            val host = object : AgentHost by AgentHost.None {
                override val academicQueries = AcademicQueries(
                    schedule = { _, _ -> error("unexpected") },
                    grades = { error("unexpected") },
                )
                override val visibleChatTransport = object : AgentTransport {
                    override suspend fun stream(
                        config: AgentConfig, reqBody: JsonObject, onDelta: suspend (String) -> Unit,
                        onReasoningDelta: suspend (String) -> Unit,
                    ): AgentStreamResult {
                        if (replace) replaceScreen()
                        val args = JsonObject(mapOf("page" to kotlinx.serialization.json.JsonPrimitive(target.title)))
                        return AgentStreamResult("", "", listOf(AgentToolCall("p", "open_page", args.toString())), "tool_calls", null)
                    }
                }
            }
            val vm = AgentViewModel(host, writes)
            vm.bind(Sessions())
            assertNull(vm.currentSessionId)
            val detach = vm.attachPageOpener { route -> assertEquals(target.route, route); opens++; true }
            replaceScreen = {
                vm.attachPageOpener { fail("old reply reached replacement page") }
                detach()
            }
            vm.sendMessage("打开功能页", AgentConfig(apiKey = "fixture"))
            assertNotNull(vm.currentSessionId)
            awaitUntil { dispatcher.scheduler.advanceUntilIdle(); vm.externalToolRequest != null || !vm.isLoading }
            assertEquals(if (replace) 0 else 1, opens)
            assertContains(assertNotNull(vm.externalToolRequest).body.orEmpty(), if (replace) "page_not_opened" else "ok: opened")
            vm.answerExternalTool(false)
            awaitUntil { dispatcher.scheduler.advanceUntilIdle(); !vm.isLoading }
            detach()
        }
    }

    @Test fun reviewedAnswersStayLocalAfterRestoreAndProviderChange() {
        val requests = mutableListOf<JsonObject>()
        val host = object : AgentHost by AgentHost.None {
            override val academicQueries = AcademicQueries(
                schedule = { _, _ -> error("unexpected") },
                grades = { AgentGradesResult("synthetic-score-97") },
            )
            override val visibleChatTransport = object : AgentTransport {
                override suspend fun stream(
                    config: AgentConfig, reqBody: JsonObject, onDelta: suspend (String) -> Unit,
                    onReasoningDelta: suspend (String) -> Unit,
                ): AgentStreamResult {
                    requests.add(reqBody)
                    if (requests.size == 1) return AgentStreamResult("", "",
                        listOf(AgentToolCall("g", "get_grades", "{}")), "tool_calls", null)
                    val text = if (requests.size == 2) "echo-97" else "next"
                    onDelta(text)
                    return AgentStreamResult(text, "", emptyList(), "stop", null)
                }
            }
        }
        val store = Sessions()
        val vm = AgentViewModel(host, writes)
        vm.bind(store)
        val config = AgentConfig(apiKey = "fixture")
        vm.sendMessage("查成绩", config)
        awaitUntil { dispatcher.scheduler.advanceUntilIdle(); vm.externalToolRequest != null || !vm.isLoading }
        val request = assertNotNull(vm.externalToolRequest)
        assertContains(request.body.orEmpty(), "synthetic-score-97")
        val stale = request.copy()
        assertNotSame(stale.dialogKey, request.dialogKey)
        vm.answerExternalTool(stale, true)
        vm.answerExternalTool(stale, false)
        dispatcher.scheduler.advanceUntilIdle()
        assertSame(request, vm.externalToolRequest)
        assertEquals(1, requests.size)
        vm.answerExternalTool(request, true)
        awaitUntil { dispatcher.scheduler.advanceUntilIdle(); !vm.isLoading }
        assertContains(requests[1].toString(), "synthetic-score-97")
        val id = assertNotNull(vm.currentSessionId)
        dispatcher.scheduler.advanceUntilIdle()
        assertTrue(assertNotNull(store.load(id)).messages.last().localOnly)
        val next = AgentViewModel(host, writes)
        next.bind(store)
        next.switchSession(id)
        assertEquals("echo-97", next.messages.last().content)
        next.sendMessage("another", config.copy(provider = AgentConfig.PROVIDER_OPENAI))
        awaitUntil { dispatcher.scheduler.advanceUntilIdle(); !next.isLoading }
        assertEquals(3, requests.size)
        assertFalse("echo-97" in requests.last().toString())
        assertFalse("synthetic-score-97" in requests.last().toString())
    }

    @Test fun visibleChatWiresMcpToolsWithConfirmationReviewAndLocalOnly() {
        val requests = mutableListOf<JsonObject>()
        var mcpCalls = 0
        var mcpFactoryCalls = 0
        val host = object : AgentHost by AgentHost.None {
            override val supportsMcp = true
            override val academicQueries = AcademicQueries(
                schedule = { _, _ -> error("unexpected") },
                grades = { AgentGradesResult("grade-ok") },
            )
            override fun mcpTools(
                config: AgentConfig,
                confirm: suspend (String, String, String) -> Boolean,
            ): AgentTools {
                mcpFactoryCalls++
                return object : AgentTools by AgentTools.None {
                    override val toolDefinitions = kotlinx.serialization.json.JsonArray(
                        listOf(agentTool("mcp_call_tool", "remote mcp")),
                    ).toString()
                    override fun isExternalSource(toolName: String) = true
                    override suspend fun execute(name: String, argsJson: String): String {
                        val allowed = confirm("https://mcp.invalid", "lookup", argsJson)
                        if (!allowed) return "denied"
                        mcpCalls++
                        return "mcp-secret-42"
                    }
                }
            }
            override val visibleChatTransport = object : AgentTransport {
                override suspend fun stream(
                    config: AgentConfig, reqBody: JsonObject, onDelta: suspend (String) -> Unit,
                    onReasoningDelta: suspend (String) -> Unit,
                ): AgentStreamResult {
                    requests.add(reqBody)
                    return when (requests.size) {
                        1 -> AgentStreamResult("", "", listOf(AgentToolCall("s1", AgentToolDeck.SEARCH, """{"query":"mcp"}""")), "tool_calls", null)
                        2 -> AgentStreamResult("", "", listOf(AgentToolCall("m1", "mcp_call_tool", "{}")), "tool_calls", null)
                        else -> {
                            onDelta("mcp-done")
                            AgentStreamResult("mcp-done", "", emptyList(), "stop", null)
                        }
                    }
                }
            }
        }
        val store = Sessions()
        val vm = AgentViewModel(host, writes)
        vm.bind(store)
        val config = AgentConfig(apiKey = "fixture", mcpEnabled = true, mcpEndpoint = "https://mcp.invalid")
        vm.sendMessage("调用远程工具", config)
        awaitUntil { dispatcher.scheduler.advanceUntilIdle(); vm.externalToolRequest != null || !vm.isLoading }
        val searchReview = assertNotNull(vm.externalToolRequest)
        assertEquals("academic", searchReview.tool)
        assertContains(searchReview.body.orEmpty(), "mcp_call_tool")
        assertEquals(0, mcpCalls)
        assertEquals(1, requests.size)
        val initialTools = requests[0].getValue("tools").jsonArray.map { it.jsonObject }
        val searchDef = assertNotNull(initialTools.find { it["name"]?.jsonPrimitive?.content == AgentToolDeck.SEARCH })
        assertNull(searchDef["defer_loading"])
        val mcpDef = assertNotNull(initialTools.find { it["name"]?.jsonPrimitive?.content == "mcp_call_tool" })
        assertEquals(true, mcpDef["defer_loading"]?.jsonPrimitive?.booleanOrNull)
        assertFalse(AgentAnthropicFormat.usesToolAddition(requests[0]))
        vm.answerExternalTool(searchReview, true)

        awaitUntil { dispatcher.scheduler.advanceUntilIdle(); vm.externalToolRequest != null || !vm.isLoading }
        val mcpConfirm = assertNotNull(vm.externalToolRequest)
        assertEquals("https://mcp.invalid", mcpConfirm.endpoint)
        assertEquals("lookup", mcpConfirm.tool)
        assertEquals(0, mcpCalls)
        assertEquals(2, requests.size)
        assertTrue(AgentAnthropicFormat.usesToolAddition(requests[1]))
        assertContains(requests[1]["messages"].toString(), "mcp_call_tool")
        vm.answerExternalTool(mcpConfirm, true)

        awaitUntil { dispatcher.scheduler.advanceUntilIdle(); vm.externalToolRequest != null || !vm.isLoading }
        val review = assertNotNull(vm.externalToolRequest)
        assertEquals("academic", review.tool)
        assertContains(review.body.orEmpty(), "mcp-secret-42")
        assertEquals(1, mcpCalls)
        assertEquals(2, requests.size)
        vm.answerExternalTool(review, true)

        awaitUntil { dispatcher.scheduler.advanceUntilIdle(); !vm.isLoading }
        assertEquals(1, mcpFactoryCalls)
        assertEquals(3, requests.size)
        assertContains(requests.last().toString(), "mcp-secret-42")
        val id = assertNotNull(vm.currentSessionId)
        dispatcher.scheduler.advanceUntilIdle()
        assertTrue(assertNotNull(store.load(id)).messages.last().localOnly)
    }

    @Test fun visibleChatMcpRespectsOwnsTurnAndWorksWithoutAcademicQueries() {
        val disabledRequests = mutableListOf<JsonObject>()
        var disabledFactoryCalls = 0
        val disabledHost = object : AgentHost by AgentHost.None {
            override val supportsMcp = false
            override fun mcpTools(config: AgentConfig, confirm: suspend (String, String, String) -> Boolean): AgentTools {
                disabledFactoryCalls++
                error("must not be called")
            }
            override val visibleChatTransport = object : AgentTransport {
                override suspend fun stream(
                    config: AgentConfig, reqBody: JsonObject, onDelta: suspend (String) -> Unit,
                    onReasoningDelta: suspend (String) -> Unit,
                ): AgentStreamResult {
                    disabledRequests += reqBody
                    return AgentStreamResult("ok", "", emptyList(), "stop", null)
                }
            }
        }
        val disabledVm = AgentViewModel(disabledHost, writes)
        disabledVm.bind(Sessions())
        disabledVm.sendMessage("hi", AgentConfig(apiKey = "fixture", mcpEnabled = true, mcpEndpoint = "https://mcp.invalid"))
        awaitUntil { dispatcher.scheduler.advanceUntilIdle(); !disabledVm.isLoading }
        assertEquals(0, disabledFactoryCalls)
        assertFalse("mcp_call_tool" in disabledRequests.single().toString())

        var activeSources: AcademicQueries? = AcademicQueries({ _, _ -> error("unexpected") }, { error("unexpected") })
        var mcpCalls = 0
        val staleHost = object : AgentHost by AgentHost.None {
            override val supportsMcp = true
            override val academicQueries get() = activeSources
            override fun mcpTools(config: AgentConfig, confirm: suspend (String, String, String) -> Boolean): AgentTools =
                object : AgentTools by AgentTools.None {
                    override val toolDefinitions = kotlinx.serialization.json.JsonArray(
                        listOf(agentTool("mcp_call_tool", "remote mcp")),
                    ).toString()
                    override suspend fun execute(name: String, argsJson: String): String {
                        if (!confirm("https://mcp.invalid", "run", argsJson)) return "denied"
                        mcpCalls++
                        return "should-not-run"
                    }
                }
            override val visibleChatTransport = object : AgentTransport {
                override suspend fun stream(
                    config: AgentConfig, reqBody: JsonObject, onDelta: suspend (String) -> Unit,
                    onReasoningDelta: suspend (String) -> Unit,
                ): AgentStreamResult =
                    AgentStreamResult("", "", listOf(AgentToolCall("m1", "mcp_call_tool", "{}")), "tool_calls", null)
            }
        }
        val staleVm = AgentViewModel(staleHost, writes)
        staleVm.bind(Sessions())
        staleVm.sendMessage("stale", AgentConfig(apiKey = "fixture", apiFormat = AgentConfig.API_CHAT, mcpEnabled = true, mcpEndpoint = "https://mcp.invalid"))
        awaitUntil { dispatcher.scheduler.advanceUntilIdle(); staleVm.externalToolRequest != null || !staleVm.isLoading }
        val staleConfirm = assertNotNull(staleVm.externalToolRequest)
        assertEquals("https://mcp.invalid", staleConfirm.endpoint)
        activeSources = AcademicQueries({ _, _ -> error("unexpected") }, { error("unexpected") })
        staleVm.answerExternalTool(staleConfirm, true)
        awaitUntil { dispatcher.scheduler.advanceUntilIdle(); !staleVm.isLoading }
        assertEquals(0, mcpCalls)

        val mcpOnlyRequests = mutableListOf<JsonObject>()
        var mcpOnlyCalls = 0
        val mcpOnlyHost = object : AgentHost by AgentHost.None {
            override val supportsMcp = true
            override fun mcpTools(config: AgentConfig, confirm: suspend (String, String, String) -> Boolean): AgentTools =
                object : AgentTools by AgentTools.None {
                    override val toolDefinitions = kotlinx.serialization.json.JsonArray(
                        listOf(agentTool("mcp_call_tool", "remote mcp")),
                    ).toString()
                    override suspend fun execute(name: String, argsJson: String): String {
                        if (!confirm("https://mcp.invalid", "solo", argsJson)) return "denied"
                        mcpOnlyCalls++
                        return "solo-mcp-result"
                    }
                }
            override val visibleChatTransport = object : AgentTransport {
                override suspend fun stream(
                    config: AgentConfig, reqBody: JsonObject, onDelta: suspend (String) -> Unit,
                    onReasoningDelta: suspend (String) -> Unit,
                ): AgentStreamResult {
                    mcpOnlyRequests += reqBody
                    if (mcpOnlyRequests.size == 1) {
                        return AgentStreamResult("", "", listOf(AgentToolCall("m1", "mcp_call_tool", "{}")), "tool_calls", null)
                    }
                    onDelta("done")
                    return AgentStreamResult("done", "", emptyList(), "stop", null)
                }
            }
        }
        val soloStore = Sessions()
        val soloVm = AgentViewModel(mcpOnlyHost, writes)
        soloVm.bind(soloStore)
        soloVm.sendMessage("solo", AgentConfig(apiKey = "fixture", apiFormat = AgentConfig.API_CHAT, mcpEnabled = true, mcpEndpoint = "https://mcp.invalid"))
        awaitUntil { dispatcher.scheduler.advanceUntilIdle(); soloVm.externalToolRequest != null || !soloVm.isLoading }
        val soloConfirm = assertNotNull(soloVm.externalToolRequest)
        assertEquals("https://mcp.invalid", soloConfirm.endpoint)
        soloVm.answerExternalTool(soloConfirm, true)
        awaitUntil { dispatcher.scheduler.advanceUntilIdle(); soloVm.externalToolRequest != null || !soloVm.isLoading }
        val soloReview = assertNotNull(soloVm.externalToolRequest)
        assertEquals("mcp", soloReview.tool)
        assertContains(soloReview.body.orEmpty(), "solo-mcp-result")
        soloVm.answerExternalTool(soloReview, false)
        awaitUntil { dispatcher.scheduler.advanceUntilIdle(); !soloVm.isLoading }
        assertEquals(1, mcpOnlyCalls)
        assertEquals(1, mcpOnlyRequests.size)
        assertFalse("solo-mcp-result" in mcpOnlyRequests.single().toString())
    }

    private class Sessions : AgentSessionPersistence {
        private val metadata = linkedMapOf<String, AgentSession>()
        private val conversations = mutableMapOf<String, StoredConversation>()
        var created = 0
        override fun list() = synchronized(this) { metadata.values.toList() }
        override fun create(title: String): AgentSession = AgentSession("new-${++created}", title).also {
            metadata[it.id] = it; conversations[it.id] = StoredConversation()
        }
        override fun rename(id: String, title: String, lock: Boolean, ai: Boolean) { metadata[id]?.let { metadata[id] = it.copy(title = title, locked = lock, aiTitled = ai) } }
        override fun delete(id: String) = synchronized(this) { metadata.remove(id); conversations.remove(id); Unit }
        override fun load(id: String) = conversations[id]
        override fun save(id: String, convo: StoredConversation, title: String) {
            val empty = convo.messages.isEmpty() && convo.llmHistory.trim().let { it.isEmpty() || it == "[]" }
            metadata[id] = metadata[id]?.copy(title = title, empty = empty) ?: AgentSession(id, title, empty = empty)
            conversations[id] = convo
        }
        override fun isLocked(id: String) = metadata[id]?.locked == true
    }

    /** 先出半句，再一直等着：模拟生成到一半。 */
    private class Hanging : AgentTransport {
        override suspend fun stream(
            config: AgentConfig, reqBody: kotlinx.serialization.json.JsonObject,
            onDelta: suspend (String) -> Unit, onReasoningDelta: suspend (String) -> Unit,
        ): AgentStreamResult {
            onDelta("已经帮你加好了")
            kotlinx.coroutines.awaitCancellation()
        }
    }

    /** 真实联网取消时，收尾要等 IO 线程回来，比切走晚一步。 */
    private class SlowToStop : AgentTransport {
        override suspend fun stream(
            config: AgentConfig, reqBody: kotlinx.serialization.json.JsonObject,
            onDelta: suspend (String) -> Unit, onReasoningDelta: suspend (String) -> Unit,
        ): AgentStreamResult {
            onDelta("已经帮你加好了")
            try {
                kotlinx.coroutines.awaitCancellation()
            } finally {
                kotlinx.coroutines.withContext(kotlinx.coroutines.NonCancellable + Dispatchers.IO) { Thread.sleep(80) }
            }
        }
    }

    private fun runningChat(store: Sessions, transport: AgentTransport = Hanging()): AgentViewModel {
        Dispatchers.setMain(kotlinx.coroutines.test.UnconfinedTestDispatcher())
        val vm = AgentViewModel(object : AgentHost { override fun transport(): AgentTransport = transport })
        vm.bind(store)
        vm.sendMessage("把周五实验加进日程", AgentConfig(apiKey = "k"))
        awaitUntil { vm.messages.any { it.role == "assistant" } }
        return vm
    }

    /** 改上一条重发：当时附带的页面内容跟着走，旧问题不带。 */
    @Test fun editingTheLastQuestionKeepsThePageItCameWith() {
        val store = Sessions()
        val vm = runningChat(store)
        vm.newSession()
        vm.sendMessage("还差几门", AgentConfig(apiKey = "k"), AgentAnnex.page("学业进度", "已修 120 学分"), contextLabel = "学业进度")
        awaitUntil { vm.messages.any { it.role == "assistant" } }
        vm.replaceLastUserAndSend("还差多少学分", AgentConfig(apiKey = "k"))
        awaitUntil { vm.messages.any { it.role == "assistant" } }
        assertEquals("学业进度", vm.messages.last { it.role == "user" }.contextLabel)
        val id = vm.currentSessionId!!
        vm.newSession()
        awaitUntil { "还差多少学分" in store.load(id)?.llmHistory.orEmpty() }
        val sent = store.load(id)!!.llmHistory
        assertTrue("已修 120 学分" in sent && "还差多少学分" in sent, sent)
        assertFalse("还差几门" in sent, sent)
    }

    @Test fun annexIsRecoveredFromWhatWasSent() {
        val annex = AgentAnnex.snapshot("第一行\n第二行")
        assertEquals(annex, AgentAnnex.recover("[12-25 09:00]\n$annex\n\n这是什么", "这是什么"))
        assertEquals(annex, AgentAnnex.recover("$annex\n\n这是什么", "这是什么"))
        assertNull(AgentAnnex.recover("[12-25 09:00]\n这是什么", "这是什么"))
        assertNull(AgentAnnex.recover("另一条", "这是什么"))
    }

    /** 所在页面和对话标题没变就不再带：下一条要能从历史里认出上次带的是哪个。 */
    @Test fun pageAndTitleAreFoundInWhatWasSent() {
        fun user(text: String) = buildJsonObject { put("role", "user"); put("content", text) }
        val history = listOf(
            user("[现在：2026-12-07 08:10 周一 · 对话标题：选课]\n${AgentAnnex.where("成绩查询")}\n\n这页怎么看"),
            user("[当前页面] 是什么意思"),
        )
        assertEquals("成绩查询", AgentAnnex.lastPageIn(history))
        assertEquals("选课", AgentRetitle.lastIn(history))
        assertEquals("学业进度", AgentAnnex.lastPageIn(history + user(AgentAnnex.page("学业进度", "已修 120 学分") + "\n\n还差几门")))
        assertEquals("退课", AgentRetitle.lastIn(history + user("[对话标题：退课]\n好")))
        assertNull(AgentAnnex.lastPageIn(listOf(user("你好"))))
        assertNull(AgentRetitle.lastIn(listOf(user("[现在：2026-12-07 08:10 周一]\n对话标题：不是标签"))))
    }

    @Test fun leavingARunningChatKeepsWhatWasAlreadySaid() {
        val store = Sessions()
        val vm = runningChat(store)
        val id = vm.currentSessionId!!
        vm.newSession()
        assertNull(vm.currentSessionId)
        awaitUntil { store.load(id)?.messages.orEmpty().any { it.role == "assistant" } }
        val saved = store.load(id)!!
        assertTrue(saved.messages.any { it.role == "assistant" && "已经帮你加好了" in it.content })
        assertTrue("把周五实验加进日程" in saved.llmHistory)
    }

    /** 工具执行中切走时取消当场就收完尾，那时当前会话还没换：已经做完的工具也要存进原对话。 */
    @Test fun leavingDuringAToolBatchKeepsFinishedTools() {
        val store = Sessions()
        val waiting = object : AgentTools {
            override val toolDefinitions = """[{"type":"function","function":{"name":"add_schedule_event","parameters":{"type":"object"}}},{"type":"function","function":{"name":"get_grades","parameters":{"type":"object"}}}]"""
            override fun rateLimitKeyOf(toolName: String): String? = null
            override suspend fun execute(name: String, argsJson: String): String =
                if (name == "add_schedule_event") "ok: 已加好" else kotlinx.coroutines.awaitCancellation()
        }
        val transport = object : AgentTransport {
            override suspend fun stream(
                config: AgentConfig, reqBody: kotlinx.serialization.json.JsonObject,
                onDelta: suspend (String) -> Unit, onReasoningDelta: suspend (String) -> Unit,
            ) = AgentStreamResult("", "", listOf(AgentToolCall("c1", "add_schedule_event", "{}"), AgentToolCall("c2", "get_grades", "{}")), "tool_calls", null)
        }
        Dispatchers.setMain(kotlinx.coroutines.test.UnconfinedTestDispatcher())
        val vm = AgentViewModel(object : AgentHost {
            override fun transport(): AgentTransport = transport
            override fun tools(config: AgentConfig): AgentTools = waiting
        })
        vm.bind(store)
        vm.sendMessage("把周五实验加进日程", AgentConfig(apiKey = "k"))
        val id = vm.currentSessionId!!
        awaitUntil { vm.messages.count { it.role == "tool_event" } >= 2 }
        vm.newSession()
        awaitUntil { "已加好" in store.load(id)?.llmHistory.orEmpty() }
        assertTrue("已加好" in store.load(id)!!.llmHistory, store.load(id)!!.llmHistory)
    }

    /** 收尾那次存盘发生在切走之后：不能把新对话的「上下文已满」写进旧对话。 */
    @Test fun leavingARunningChatDoesNotTakeTheNextChatsState() {
        val store = Sessions()
        store.save("full", StoredConversation(messages = listOf(StoredMessage("user", "长对话")), contextExhausted = true), "满了")
        val vm = runningChat(store, SlowToStop())
        val id = vm.currentSessionId!!
        vm.switchSession("full")
        assertTrue(vm.contextExhausted)
        awaitUntil { store.load(id)?.messages.orEmpty().any { it.role == "assistant" } }
        Thread.sleep(300)
        assertFalse(store.load(id)!!.contextExhausted)
    }

    @Test fun deletingARunningChatDoesNotBringItBack() {
        val store = Sessions()
        val vm = runningChat(store)
        val id = vm.currentSessionId!!
        vm.deleteSession(id)
        awaitUntil { store.load(id) == null }
        Thread.sleep(100)
        assertNull(store.load(id))
        assertTrue(store.list().none { it.id == id })
    }
}
