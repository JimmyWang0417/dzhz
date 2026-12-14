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
}
