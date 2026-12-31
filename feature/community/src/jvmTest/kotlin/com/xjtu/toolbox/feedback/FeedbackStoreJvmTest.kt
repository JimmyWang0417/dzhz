package com.xjtu.toolbox.feedback

import com.xjtu.toolbox.platform.keyValueStore
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** 反馈的本地账本（[FeedbackStore]）在 JVM 上的口径。 */
class FeedbackStoreJvmTest {

    private val raw = keyValueStore("feedback")

    @BeforeTest
    fun clearStore() {
        raw.clear()
    }

    @Test
    fun `工单账本：落在 feedback 的 tickets 上，最新在前且全部保留`() {
        for (i in 1..25) {
            FeedbackStore.addTicket(FeedbackStore.Ticket("T${i}0000000", "类型$i", "内容$i", i.toLong()))
        }
        val tickets = FeedbackStore.tickets()
        assertEquals(25, tickets.size, "不设上限")
        assertEquals("T250000000", tickets.first().id, "最新的在最前面")
        assertEquals(25L, tickets.first().createdAt)
        assertEquals("T10000000", tickets.last().id, "最早那条还在")
        assertTrue(raw.getString("tickets")!!.startsWith("[{"), "落的是一个 JSON 数组：${raw.getString("tickets")}")
    }

    @Test
    fun `版本评价不进「我提过的」：旧版本记下的也滤掉，下次写账本时不再存`() {
        FeedbackStore.addTicket(FeedbackStore.Ticket("T1000000000", "版本评价", "旧版本记下的评价", 1L))
        FeedbackStore.addTicket(FeedbackStore.Ticket("T2000000000", "有bug", "课表打不开", 2L))
        assertEquals(listOf("T2000000000"), FeedbackStore.tickets().map { it.id })
        assertFalse("版本评价" in raw.getString("tickets")!!, "写账本时已经丢掉：${raw.getString("tickets")}")
    }

    @Test
    fun `新回复：看过算已读，回复内容变了重新算`() {
        val first = mapOf("T1" to FeedbackReply("收到", "", ""), "T2" to FeedbackReply("已修", "", ""))
        assertEquals(setOf("T1", "T2"), FeedbackStore.unread(first))
        FeedbackStore.markRead(first)
        assertEquals(emptySet(), FeedbackStore.unread(first))
        val edited = first + ("T1" to FeedbackReply("收到，下个版本修", "", ""))
        assertEquals(setOf("T1"), FeedbackStore.unread(edited), "T1 的回复改了 ⇒ 又是新回复")
        assertEquals(2, raw.getStringSet("read_replies")!!.size, "落在 read_replies 上")
    }

    @Test
    fun `分类归一：旧名归进四类，认不出的算其他`() {
        assertEquals("有bug", FeedbackStore.normalizeCategory("功能坏了"))
        assertEquals("待改进", FeedbackStore.normalizeCategory("有点难用"))
        assertEquals("新点子", FeedbackStore.normalizeCategory("想要新功能"))
        assertEquals("其他", FeedbackStore.normalizeCategory("认不出的分类"))
        assertEquals("有bug", FeedbackStore.normalizeCategory("有bug"))
    }

    @Test
    fun `回复缓存：键值对往返（进页面先拿它画）`() {
        FeedbackStore.cacheReplies(mapOf("TA" to FeedbackReply("示例回复", "2026-10-01 12:00", "user1")))
        val cached = FeedbackStore.cachedReplies()
        assertEquals(setOf("TA"), cached.keys)
        assertEquals(FeedbackReply("示例回复", "2026-10-01 12:00", "user1"), cached.getValue("TA"))
        assertEquals(listOf(FeedbackReplyItem("示例回复", "2026-10-01 12:00", "user1")), cached.getValue("TA").items, "只回复过一次的也能显示")

        val twice = FeedbackReply("第二条", "", "user2", listOf(FeedbackReplyItem("第一条", "", "user1"), FeedbackReplyItem("第二条", "", "user2")))
        FeedbackStore.cacheReplies(mapOf("TA" to twice))
        assertEquals(twice, FeedbackStore.cachedReplies().getValue("TA"), "逐条的回复也存下来")
    }

    @Test
    fun `公开问答缓存：问题或回答为空的那几条直接丢掉`() {
        FeedbackStore.cachePublicQa(
            listOf(
                FeedbackPublicQa("示例提问", "示例回答", "想要新功能"),
                FeedbackPublicQa("", "只有回答"),
                FeedbackPublicQa("只有提问", ""),
            ),
        )
        val cached = FeedbackStore.cachedPublicQa()
        assertEquals(1, cached.size, "两份不完整的都该被丢掉：$cached")
        assertEquals("示例提问", cached.single().question)
        assertEquals("想要新功能", cached.single().category)
    }

    @Test
    fun `弹问卷的闸门：没配后端不弹、新版本刚装不弹、用得太少不弹、记过账就不再弹`() {
        assertFalse(
            FeedbackStore.shouldPrompt(versionCode = 90, usageCount = 100, isConfigured = true),
            "新版本第一次见到 ⇒ 只记下装上的时间，满 3 天才问",
        )
        // 89 版很早以前就装上了
        raw.putString("prompt_version_seen", "89:0")
        assertFalse(
            FeedbackStore.shouldPrompt(versionCode = 89, usageCount = 100, isConfigured = false),
            "后端没配 ⇒ 从不弹（搬迁前读的是 FeedbackApi.isConfigured）",
        )
        assertFalse(
            FeedbackStore.shouldPrompt(versionCode = 89, usageCount = 7, isConfigured = true),
            "用了不到 8 次 ⇒ 不弹",
        )
        assertTrue(
            FeedbackStore.shouldPrompt(versionCode = 89, usageCount = 8, isConfigured = true),
            "够次数、没记过账、距上次超过两周 ⇒ 该弹",
        )
        FeedbackStore.markPrompted(versionCode = 89)
        assertFalse(
            FeedbackStore.shouldPrompt(versionCode = 89, usageCount = 100, isConfigured = true),
            "这个版本已经问过 ⇒ 不再问",
        )
        assertEquals("89", raw.getString("prompt_done_version"))
    }

    @Test
    fun `匿名标识：桌面没有设备标识 ⇒ 退回本机随机 ID，但同一份数据下稳定`() {
        val id = FeedbackStore.anonId()
        assertEquals(8, id.length, "8 位（搬迁前是 UUID 的前 8 位十六进制）")
        assertTrue(id.all { it in "0123456789abcdef" }, "十六进制：$id")
        assertEquals(id, FeedbackStore.anonId(), "已经落盘 ⇒ 每次都一样")
        assertEquals(id, raw.getString("anon_id"))
    }

    @Test
    fun `工单号：T 开头、长度与字母表都在 TICKET_RE 认得的范围内`() {
        val tickets = (1..20).map { FeedbackStore.newTicket() }
        val re = Regex("""T[A-Z0-9]{8,16}""")
        assertTrue(tickets.all { re.matches(it) }, "工单号形状变了：$tickets")
        assertEquals(11, tickets.first().length, "T + 10 位")
        assertEquals(20, tickets.toSet().size, "20 次生成不该撞号")
    }
}
