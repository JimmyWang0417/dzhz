package com.xjtu.toolbox.agent

import com.xjtu.toolbox.FakeCampusProxy
import com.xjtu.toolbox.auth.AccountType
import com.xjtu.toolbox.auth.SiteSession
import com.xjtu.toolbox.demo.DemoScheduleHost
import com.xjtu.toolbox.emptyroom.StudySeat
import com.xjtu.toolbox.emptyroom.StudySeatStore
import com.xjtu.toolbox.platform.Brief
import com.xjtu.toolbox.platform.BriefMessages
import com.xjtu.toolbox.util.nowOnCampus
import com.xjtu.toolbox.yellowpage.YellowPageSource
import com.xjtu.toolbox.zyxf.ZyxfSaver
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import java.io.OutputStream
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** `get_empty_rooms` 的「我坐这儿」：用演示数据，不碰学校系统。 */
class StudySeatToolTest {
    // 建工具表会顺带建出进程级的网络客户端：先装好假上游，不然同一进程里后面的登录测试会连到真的学校站点
    init { FakeCampusProxy.installFakeUpstreams() }

    private val demo = DemoScheduleHost()
    private val account = demo.login.accountId

    private fun tools(vararg honored: AgentCapability, interactive: Boolean = false) = AgentToolRegistry(
        env = object : AgentToolEnv {
            override val sessionManager = null
            override val activeUsername = demo.student.studentId
            override val accountType = AccountType.UNDERGRADUATE
            override val cache = demo.cache(account)
            override val customCourses = demo.customCourses
            override val cardStore = null
            override val emptyRoomStore = null
            override fun yellowPage(): YellowPageSource = error("unused")
            override fun nickname() = demo.student.name
            override fun cardInfo() = demo.student.cardInfo
            override suspend fun ywtbIdentity(site: SiteSession): Pair<String, String>? = null
            override fun profileOrgs() = null to null
            override val docBackend: AgentDocBackend get() = error("unused")
            override val zyxfSaver = object : ZyxfSaver {
                override fun save(fileName: String, mimeType: String, write: (OutputStream) -> Long): String? = null
            }
            override fun saveDownload(name: String, bytes: ByteArray): String? = null
        },
        host = object : AgentHost by AgentHost.None {
            override val honored = honored.toSet()
        },
        allowInteractiveLogin = interactive,
        demo = demo,
    )

    private fun seatIn(room: String) = StudySeat(room, nowOnCampus().date.toString(), scheduleKnown = true)

    private fun AgentToolRegistry.approval(args: String, tainted: Boolean = true) =
        approvalFor("get_empty_rooms", args, ToolCallContext(tainted))

    /** 用的是真时钟：中途跨过一分钟（可能正好到了上课时间）就从头再来一遍，只认同一分钟里跑完的结果。 */
    private suspend fun withinOneMinute(block: suspend () -> Unit) {
        while (true) {
            val before = nowOnCampus()
            val result = runCatching { block() }
            val after = nowOnCampus()
            if (before.date == after.date && before.hour == after.hour && before.minute == after.minute) return result.getOrThrow()
            StudySeatStore.clear(account)
        }
    }

    @AfterTest
    fun reset() {
        StudySeatStore.clear(account)
        BriefMessages.sink = null
    }

    @Test
    fun `没列这一档的端不画参数，硬传也不写`() = runTest {
        val tools = tools()
        assertFalse("\"seat\"" in tools.toolDefinitions)
        assertTrue("\"seat\"" in tools(AgentCapability.STUDY_SEAT).toolDefinitions)
        StudySeatStore.mark(seatIn("主楼A-101"), account)
        assertTrue("not_supported" in tools.execute("get_empty_rooms", """{"seat":"clear"}"""))
        assertEquals("主楼A-101", StudySeatStore.current(account)?.room)
    }

    @Test
    fun `读过外部内容以后，记下和取消都要用户点头，查询不用`() {
        val tools = tools(AgentCapability.STUDY_SEAT)
        assertNull(tools.approval("""{"building":"主楼A","until":"18:00"}"""))
        assertNull(tools.approval("""{"room":"主楼A-101"}"""))
        assertEquals("主楼A-203", tools.approval("""{"seat":" SET ","room":"主楼A-203"}""")?.detail)
        val inChat = tools(AgentCapability.STUDY_SEAT, interactive = true)
        assertNull(inChat.approval("""{"seat":"set","room":"主楼A-203"}""", tainted = false))
        // 自动卡片里没有地方撤销
        assertNotNull(tools.approval("""{"seat":"set","room":"主楼A-203"}""", tainted = false))
        // 没记过就没什么可取消的
        assertNull(tools.approval("""{"seat":"clear"}"""))
        StudySeatStore.mark(seatIn("主楼A-101"), account)
        assertEquals("主楼A-101", tools.approval("""{"seat":"clear"}""")?.detail)
        assertTrue("主楼A-101" in assertNotNull(tools.approval("""{"seat":"set","room":"主楼A-203"}""")).detail)
    }

    @Test
    fun `问一间、记下、再问、取消`() = runTest {
        withinOneMinute {
            val tools = tools(AgentCapability.STUDY_SEAT)
            // 三间总有一间此刻没课
            val free = listOf("主楼A-101", "主楼A-203", "主楼C-105", "仲英楼-202").first {
                "正在上课" !in tools.execute("get_empty_rooms", """{"room":"$it"}""")
            }
            // 问一间时带上时刻也要答：23:59 之前没课才算能坐到
            val asked = tools.execute("get_empty_rooms", """{"room":"$free","until":"23:59"}""")
            assertTrue((if ("教室今天没有课了" in asked) "｜能一直坐到 23:59" else "｜不能一直坐到 23:59") in asked, asked)
            val loose = free.replace("-", "") + "教室"
            val marked = tools.execute("get_empty_rooms", """{"seat":"set","room":"$loose"}""")
            assertTrue(marked.startsWith("ok: marked; room: $free; 教室"), marked)
            assertEquals(free, StudySeatStore.current(account)?.room)
            assertTrue("my_seat: $free（教室" in tools.execute("get_empty_rooms", """{"campus":"兴庆校区","building":"主楼A","view":"slots"}"""))
            assertTrue("ok: cleared; room: $free" in tools.execute("get_empty_rooms", """{"seat":"clear"}"""))
            assertNull(StudySeatStore.current(account))
        }
    }

    @Test
    fun `换了一间以后撤销，回到原来那间`() = runTest {
        var undo: Brief.Undo? = null
        BriefMessages.sink = { undo = it as? Brief.Undo }
        withinOneMinute {
            val tools = tools(AgentCapability.STUDY_SEAT, interactive = true)
            val free = listOf("主楼A-101", "主楼A-203", "主楼C-105", "仲英楼-202").first {
                "正在上课" !in tools.execute("get_empty_rooms", """{"room":"$it"}""")
            }
            StudySeatStore.mark(seatIn("主楼D-001"), account)
            withContext(AgentCallSink()) { tools.execute("get_empty_rooms", """{"seat":"set","room":"$free"}""") }
            assertEquals(free, StudySeatStore.current(account)?.room)
            assertNotNull(undo).onUndo()
            withContext(Dispatchers.Default) { withTimeout(5_000) { while (StudySeatStore.current(account)?.room != "主楼D-001") delay(10) } }
        }
    }

    @Test
    fun `教室名对不上不写`() = runTest {
        val tools = tools(AgentCapability.STUDY_SEAT)
        assertTrue("error: not_found" in tools.execute("get_empty_rooms", """{"seat":"set","room":"主楼A-999"}"""))
        assertTrue("missing_param" in tools.execute("get_empty_rooms", """{"seat":"set"}"""))
        assertNull(StudySeatStore.current(account))
    }
}
