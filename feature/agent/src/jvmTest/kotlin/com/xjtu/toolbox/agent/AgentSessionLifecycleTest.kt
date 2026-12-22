package com.xjtu.toolbox.agent

import kotlin.test.*
import kotlinx.serialization.json.JsonObject
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.cancel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain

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
}
