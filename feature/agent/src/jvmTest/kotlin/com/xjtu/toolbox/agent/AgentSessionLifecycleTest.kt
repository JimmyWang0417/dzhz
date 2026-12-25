package com.xjtu.toolbox.agent

import kotlin.test.*
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain

class AgentSessionLifecycleTest {
    @BeforeTest fun setUp() = Dispatchers.setMain(StandardTestDispatcher())
    @AfterTest fun tearDown() = Dispatchers.resetMain()

    /** 删空会话、写盘都在后台队列里跑：等它落地。 */
    private fun awaitUntil(check: () -> Boolean) {
        val deadline = System.currentTimeMillis() + 3_000
        while (!check() && System.currentTimeMillis() < deadline) Thread.sleep(5)
    }

    @Test fun openingAndRepeatedlyStartingNewChatsDoesNotSaveEmptyConversations() {
        val store = Sessions()
        val vm = AgentViewModel(AgentHost.None)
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
        val vm = AgentViewModel(AgentHost.None)
        vm.bind(store)
        // 只按索引里的 empty 标记清，不逐份读正文；列表里立刻就没有空会话
        assertEquals(setOf("text", "image", "context", AgentPushFocus.SESSION_ID), vm.sessions.map { it.id }.toSet())
        awaitUntil { store.list().size == 4 }
        assertEquals(setOf("text", "image", "context", AgentPushFocus.SESSION_ID), store.list().map { it.id }.toSet())
        assertEquals(0, store.created)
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
