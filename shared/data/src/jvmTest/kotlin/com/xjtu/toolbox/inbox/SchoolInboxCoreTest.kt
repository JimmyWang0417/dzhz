package com.xjtu.toolbox.inbox

import com.xjtu.toolbox.inbox.SchoolInboxEndpoint.BOOKINGS
import com.xjtu.toolbox.inbox.SchoolInboxEndpoint.BUS
import com.xjtu.toolbox.inbox.SchoolInboxEndpoint.MESSAGES
import com.xjtu.toolbox.inbox.SchoolInboxEndpoint.TODOS
import com.xjtu.toolbox.util.safeParseJsonObject
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.runBlocking
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertSame
import kotlin.test.assertTrue
import kotlin.time.Clock
import kotlin.time.Instant

class SchoolInboxCoreTest {
    private val now = Instant.parse("2026-12-17T04:00:00Z")
    private val store = MemoryStorage()
    private val core = SchoolInboxCore(store, object : Clock {
        override fun now() = now
    })
    private val account = "synthetic-a"

    @Test
    fun `四路顺序固定，代次通过后按账号发布，TTL 由消息成功推进`() = runBlocking {
        val transport = ScriptedTransport(
            MESSAGES to ok("""{"data":{"list":[{"id":"m","content":"<p>正文 (测试来源)</p>","editTime":"2026-12-17 11:00:00.123"}]}}"""),
            TODOS to ok("""{"data":{"items":[{"taskId":"t","title":"待办","timeOut":true}]}}"""),
            BOOKINGS to ok("""{"data":{"total":2}}"""),
            BUS to ok("""{"data":{"total":"1"}}"""),
        )
        val publishes = mutableListOf<InboxData>()
        core.refresh(transport, account) { publish ->
            publish()
            publishes += store[account]
        }
        assertEquals(listOf(MESSAGES, TODOS, BOOKINGS, BUS), transport.calls)
        assertEquals(3, publishes.size)
        val messages = publishes[0]
        assertEquals(now.toEpochMilliseconds(), messages.schoolFetchedAt)
        assertEquals("school:m", messages.messages.single().id)
        assertEquals("测试来源", messages.messages.single().title)
        assertEquals(Instant.parse("2026-12-17T03:00:00Z").toEpochMilliseconds(), messages.messages.single().time)
        assertTrue(messages.todos.isEmpty())
        assertEquals("已超时", publishes[1].todos.getValue(InboxCategories.SCHOOL_TODO).single().body)
        assertEquals(
            listOf("预约中心 有 2 个待使用的预约", "校车 有 1 个待使用的预约"),
            publishes[2].todos.getValue(InboxCategories.BOOKING).map { it.title },
        )
        assertEquals(30L * 60 * 1000, SchoolInboxCore.TTL_MS)
        assertFalse(core.isDue(account, messages.schoolFetchedAt + SchoolInboxCore.TTL_MS - 1))
        assertTrue(core.isDue(account, messages.schoolFetchedAt + SchoolInboxCore.TTL_MS))
        assertTrue(core.isDue(null))

        core.refresh(transport, null) { /* 代次已经失效 */ }
        assertEquals(InboxData(), store[null])
        assertEquals(publishes.last(), store[account])
    }

    @Test
    fun `两路预约都失败时保留旧预约，任一路成功为空仍整类替换`() = runBlocking {
        val oldTodo = InboxItem("todo:old", InboxCategories.SCHOOL_TODO, "测试", "旧待办")
        val oldBooking = InboxItem("booking:old", InboxCategories.BOOKING, "测试", "旧预约")
        val old = InboxData(
            todos = mapOf(InboxCategories.SCHOOL_TODO to listOf(oldTodo), InboxCategories.BOOKING to listOf(oldBooking)),
            schoolFetchedAt = 123L,
        )
        store[account] = old
        val responses = arrayOf(
            MESSAGES to SchoolInboxResponse(503, """{"data":[]}"""),
            TODOS to ok("""{"code":500,"data":null}"""),
            BUS to ok("""{"data":null}"""),
        )
        core.refresh(ScriptedTransport(*responses, BOOKINGS to SchoolInboxResponse(502, "")), account)
        assertEquals(old, store[account])

        core.refresh(ScriptedTransport(*responses, BOOKINGS to ok("""{"data":{"total":0}}""")), account)
        assertEquals(old.copy(todos = old.todos + (InboxCategories.BOOKING to emptyList())), store[account])
    }

    @Test
    fun `只刷新事务待办，同一空列表只更新目标账号的该类待办`() = runBlocking {
        val todo = InboxItem("todo:old", InboxCategories.SCHOOL_TODO, "测试", "旧待办")
        val old = InboxData(todos = mapOf(InboxCategories.SCHOOL_TODO to listOf(todo)), schoolFetchedAt = 123L)
        store[account] = old
        store[null] = old
        val transport = ScriptedTransport(TODOS to ok("""{"data":[]}"""))
        core.refreshTodos(transport, null)
        assertEquals(listOf(TODOS), transport.calls)
        assertEquals(old.copy(todos = mapOf(InboxCategories.SCHOOL_TODO to emptyList())), store[null])
        assertEquals(old, store[account])
    }

    @Test
    fun `取消从全量与单路刷新传播，预约合并不会提前发布`() = runBlocking {
        val cancelled = CancellationException("synthetic cancellation")
        val calls = mutableListOf<SchoolInboxEndpoint>()
        val transport = SchoolInboxTransport { endpoint ->
            calls += endpoint
            when (endpoint) {
                BOOKINGS -> ok("""{"data":{"total":1}}""")
                BUS -> throw cancelled
                else -> SchoolInboxResponse(503, "")
            }
        }
        assertSame(cancelled, assertFailsWith<CancellationException> { core.refresh(transport, account) })
        assertEquals(listOf(MESSAGES, TODOS, BOOKINGS, BUS), calls)
        assertEquals(InboxData(), store[account])
        assertSame(cancelled, assertFailsWith<CancellationException> {
            core.refreshTodos(SchoolInboxTransport { throw cancelled }, account)
        })
        assertEquals(InboxData(), store[account])
    }

    @Test
    fun `校园时间保留旧格式的月底和午夜处理，无法识别时为零`() {
        val root = """{"data":[
            {"id":"month-end","editTime":"2026-02-30 24:00:00"},
            {"id":"unknown","editTime":"2026-02-30T10:00:00"}
        ]}""".safeParseJsonObject()
        val items = core.parseMessages(root)
        assertEquals(Instant.parse("2026-02-28T16:00:00Z").toEpochMilliseconds(), items[0].time)
        assertEquals(0L, items[1].time)
    }

    @Test
    fun invalidMessageEnvelopeDoesNotAdvanceTtlOrBlockOtherFeeds() = runBlocking {
        core.refresh(ScriptedTransport(
            MESSAGES to ok("""{"code":500,"data":null}"""),
            TODOS to ok("""{"data":[{"title":"fixture"}]}"""),
            BOOKINGS to ok("""{"data":{"total":0}}"""),
            BUS to ok("""{"data":{"total":0}}"""),
        ), account)
        assertEquals(0L, store[account].schoolFetchedAt)
        assertEquals("fixture", store[account].todos[InboxCategories.SCHOOL_TODO]?.single()?.title)
    }

    @Test
    fun sourceGatesSilentReadsAndGuardsSingleTodoPublish() = runBlocking {
        val modes = mutableListOf<Boolean>()
        val calls = mutableListOf<SchoolInboxEndpoint>()
        val dispatcher = kotlinx.coroutines.Dispatchers.Default
        val transport = SchoolInboxTransport { endpoint ->
            calls += endpoint
            if (endpoint == MESSAGES) ok("""{"data":[]}""")
            else if (endpoint == TODOS) ok("""{"data":[{"title":"test"}]}""")
            else ok("""{"data":{"total":0}}""")
        }
        fun source(silent: Boolean, publish: Boolean) = SchoolInboxSource(
            connect = { id, interactive ->
                assertEquals(account, id)
                modes += interactive
                transport
            },
            dispatcher = dispatcher, silent = silent, core = core,
            publishIfCurrent = { if (publish) it() },
            online = { true },
        )
        val oldMessage = InboxItem("lms-message:fixture", InboxCategories.school("思源学堂"), "思源学堂", "历史消息")
        val readAt = mapOf(oldMessage.id to 123L)
        store[account] = InboxData(messages = listOf(oldMessage), readAt = readAt)
        source(false, false).refreshSchoolTodos(account)
        assertTrue(store[account].todos.isEmpty())
        assertEquals(listOf(TODOS), calls)
        source(true, true).refresh(account)
        source(true, true).refresh(account)
        source(false, true).refresh(account)
        assertEquals(listOf(false, false, true), modes)
        val fullRefresh = listOf(MESSAGES, TODOS, BOOKINGS, BUS)
        assertEquals(listOf(TODOS) + fullRefresh + fullRefresh, calls)
        assertEquals(listOf(oldMessage), store[account].messages)
        assertEquals(readAt, store[account].readAt)
        assertTrue(store[account].schoolFetchedAt > 0)
    }

    @Test
    fun ownerChangeStopsTheRemainingRequests() = runBlocking {
        var requests = 0
        val transport = SchoolInboxTransport {
            requests++
            throw com.xjtu.toolbox.auth.AccountSwitchedException("")
        }
        assertFailsWith<com.xjtu.toolbox.auth.AccountSwitchedException> { core.refresh(transport, account) }
        assertEquals(1, requests)
        assertEquals(InboxData(), store[account])
    }

    private fun ok(body: String) = SchoolInboxResponse(200, body)

    private class ScriptedTransport(vararg responses: Pair<SchoolInboxEndpoint, SchoolInboxResponse>) : SchoolInboxTransport {
        private val responses = responses.toMap()
        val calls = mutableListOf<SchoolInboxEndpoint>()

        override suspend fun get(endpoint: SchoolInboxEndpoint): SchoolInboxResponse {
            calls += endpoint
            return responses.getValue(endpoint)
        }
    }

    private class MemoryStorage : SchoolInboxStorage {
        private val data = mutableMapOf<String?, InboxData>()
        operator fun get(account: String?) = data[account] ?: InboxData()
        operator fun set(account: String?, snapshot: InboxData) { data[account] = snapshot }

        override fun schoolFetchedAt(account: String?) = get(account).schoolFetchedAt
        override fun schoolFailedAt(account: String?) = get(account).schoolFailedAt
        override fun setSchoolFailedAt(at: Long, account: String?) {
            data[account] = get(account).copy(schoolFailedAt = at)
        }
        override fun post(items: List<InboxItem>, account: String?) {
            data[account] = get(account).let { it.copy(messages = it.messages + items) }
        }
        override fun setSchoolFetchedAt(at: Long, account: String?) {
            data[account] = get(account).copy(schoolFetchedAt = at)
        }
        override fun setTodos(category: String, items: List<InboxItem>, account: String?) {
            data[account] = get(account).let { it.copy(todos = it.todos + (category to items)) }
        }
        override fun todos(category: String, account: String?) = get(account).todos[category].orEmpty()
    }
}
