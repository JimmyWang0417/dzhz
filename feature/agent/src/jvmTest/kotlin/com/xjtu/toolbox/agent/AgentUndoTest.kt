package com.xjtu.toolbox.agent

import com.xjtu.toolbox.demo.DemoScheduleHost
import com.xjtu.toolbox.platform.Brief
import com.xjtu.toolbox.platform.BriefMessages
import com.xjtu.toolbox.schedule.CourseItem
import com.xjtu.toolbox.schedule.ScheduleCache
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import kotlinx.datetime.LocalDate
import kotlinx.serialization.json.JsonObject
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** 小岱直接做完的几件事：不先问，做完说一声，能撤回原样。 */
class AgentUndoTest {
    private val briefs = mutableListOf<Brief.Undo>()
    private val notices = mutableListOf<String>()
    private val host = DemoScheduleHost()
    private val cache = host.cache(null)
    private val events = host.customCourses
    private var store = AgentMemoryTest.FakeStore()
    private val memory = AgentMemory(storeOf = { store }, legacyStoreOf = null)
    @Volatile private var refreshed = 0

    private val tools = object : AgentToolBase(memory, interactive = true, Dispatchers.Unconfined) {
        override val toolDefinitions = "[]"
        override suspend fun run(name: String, args: JsonObject): String = when (name) {
            "preference" -> changePreference(args)
            "add_schedule_event" -> addScheduleEvent(args, "me", cache, events, { error("课表已在本机，不该再取") }) { refreshed++ }
            else -> fileSaved("讲义.pdf")
        }
    }

    init {
        ScheduleCache.writeCurrentTerm(cache, TERM)
        ScheduleCache.writeStartDate(cache, TERM, LocalDate(2026, 9, 14))
        ScheduleCache.writeRawCourses(cache, TERM, listOf(CourseItem("线性代数", "示例老师", "甲楼", "1", 1, 1, 2, "M1")))
    }

    @BeforeTest
    fun listen() {
        AgentUndo.resetForTest()
        BriefMessages.sink = { if (it is Brief.Undo) briefs += it else notices += it.text }
    }

    @AfterTest
    fun release() { BriefMessages.sink = null }

    /** 走调度循环时带着自己的格子；卡片按钮不带。 */
    private suspend fun byAgent(name: String, args: String) = withContext(AgentCallSink()) { tools.execute(name, args) }

    /** 撤销在后台一件一件做。 */
    private suspend fun eventually(done: suspend () -> Boolean) =
        withContext(Dispatchers.Default) { withTimeout(5_000) { while (!done()) delay(5) } }

    @Test
    fun `平时都不问，读过外部内容以后只有存文件不问`() {
        val calls = mapOf("preference" to """{"key":"食堂","value":"康桥"}""", "add_schedule_event" to EVENT, "save_file" to """{"source":"zyxf","file_id":1}""")
        for ((name, args) in calls) assertNull(tools.approvalFor(name, args, ToolCallContext()), name)
        val asked = calls.filter { (name, args) -> tools.approvalFor(name, args, ToolCallContext(tainted = true)) != null }.keys
        assertEquals(setOf("preference", "add_schedule_event"), asked)
    }

    @Test
    fun `连着改几处合成一条，点一次全部恢复原样`() = runTest {
        memory.remember("食堂", "康桥")
        memory.remember("口味", "清淡")
        val before = memory.all()
        byAgent("preference", """{"key":"食堂","value":"梧桐苑"}""")
        byAgent("preference", """{"key":"食堂","value":"东区"}""")
        byAgent("preference", """{"key":"口味"}""")
        byAgent("preference", """{"key":"作息","value":"早起"}""")
        assertEquals(listOf("食堂" to "东区", "作息" to "早起"), memory.all())
        byAgent("add_schedule_event", EVENT)
        // 存文件的提示不能顶掉还没收起的撤销
        byAgent("save_file", "{}")
        assertTrue("讲义.pdf" in notices.single())
        assertEquals(5, briefs.size)
        assertEquals(5, briefs.map { it.text }.distinct().size, "文字相同会被提示条再并一次")
        briefs.last().onUndo()
        eventually { memory.all() == before && events.getByTerm("me", TERM).isEmpty() }

        // 撤销过的不再算进下一条
        byAgent("preference", """{"key":"食堂","value":"梧桐苑"}""")
        assertEquals(briefs.first().text, briefs.last().text)
    }

    @Test
    fun `撤销写回当时的账号，之后用户自己改过的不动`() = runTest {
        val mine = store
        byAgent("preference", """{"key":"食堂","value":"康桥"}""")
        store = AgentMemoryTest.FakeStore()
        memory.remember("食堂", "另一个账号")
        val other = store
        briefs.single().onUndo()
        eventually { mine.getString("食堂") == null && mine.getString("__order") == "" }
        assertEquals(listOf("食堂" to "另一个账号"), AgentMemory(storeOf = { other }, legacyStoreOf = null).all())
        store = mine
        assertTrue(memory.all().isEmpty())

        byAgent("preference", """{"key":"食堂","value":"康桥"}""")
        memory.remember("食堂", "自己改的")
        byAgent("preference", """{"key":"作息","value":"早起"}""")
        briefs.last().onUndo()
        eventually { mine.getString("作息") == null }
        assertEquals(listOf("食堂" to "自己改的"), memory.all())
    }

    @Test
    fun `日程撤销后删掉，只删刚加的那条`() = runTest {
        tools.execute("add_schedule_event", EVENT)
        assertTrue(briefs.isEmpty(), "卡片上用户自己点的不提示")
        assertTrue(byAgent("add_schedule_event", EVENT.replace("讨论", "组会").replace("20:00", "21:30")).startsWith("ok: added"))
        assertEquals(listOf("讨论", "组会"), events.getByTerm("me", TERM).map { it.courseName })
        briefs.single().onUndo()
        eventually { refreshed == 3 }
        assertEquals(listOf("讨论"), events.getByTerm("me", TERM).map { it.courseName })
    }

    @Test
    fun `存文件说明存到哪里，按钮是打开`() = runTest {
        byAgent("save_file", "{}")
        val told = assertNotNull(briefs.singleOrNull())
        assertTrue("讲义.pdf" in told.text)
        assertNotNull(told.action)
    }

    @Test
    fun `没写键名的偏好不动已有的`() = runTest {
        memory.remember("食堂", "康桥")
        assertTrue("missing_param" in byAgent("preference", """{"key":"","value":"x","old_key":"食堂"}"""))
        assertEquals(listOf("食堂" to "康桥"), memory.all())
        assertTrue(briefs.isEmpty())
        val asked = assertNotNull(tools.approvalFor("preference", """{"key":"吃饭","value":"东区","old_key":"食堂"}""", ToolCallContext(tainted = true)))
        assertTrue("食堂" in asked.detail, asked.detail)
        // 归设置管的写不进来，不先问一次
        assertNull(tools.approvalFor("preference", """{"key":"校区","value":"创新港"}""", ToolCallContext(tainted = true)))
    }

    private companion object {
        const val TERM = "fixture"
        const val EVENT = """{"title":"讨论","date":"2026-09-14","start":"20:00"}"""
    }
}
