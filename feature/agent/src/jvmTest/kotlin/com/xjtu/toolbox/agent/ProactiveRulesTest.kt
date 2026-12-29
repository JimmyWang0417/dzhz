package com.xjtu.toolbox.agent

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 主动提醒三档（关 / 少 / 标准）的判断逻辑。
 *
 * [ProactiveRules.alertsAllowed]、[ProactiveRules.chatterAllowed]、
 * [ProactiveRules.globalCooldownMs] 都是不碰存储、不碰时间的纯函数，直接对着
 * [ProactiveLevel] 断言即可。
 */
class ProactiveRulesTest {

    @Test
    fun `关档完全不允许生成气泡`() {
        assertFalse(ProactiveRules.alertsAllowed(ProactiveLevel.OFF))
        assertFalse(ProactiveRules.chatterAllowed(ProactiveLevel.OFF))
    }

    @Test
    fun `少档允许正事提醒但不允许闲聊`() {
        assertTrue(ProactiveRules.alertsAllowed(ProactiveLevel.LOW))
        assertFalse(ProactiveRules.chatterAllowed(ProactiveLevel.LOW))
    }

    @Test
    fun `标准档正事和闲聊都允许`() {
        assertTrue(ProactiveRules.alertsAllowed(ProactiveLevel.STANDARD))
        assertTrue(ProactiveRules.chatterAllowed(ProactiveLevel.STANDARD))
    }

    @Test
    fun `少档把全局冷却拉长到一小时`() {
        assertEquals(60 * 60 * 1000L, ProactiveRules.globalCooldownMs(ProactiveLevel.LOW))
    }

    @Test
    fun `标准档全局冷却维持十五分钟不变`() {
        assertEquals(15 * 60 * 1000L, ProactiveRules.globalCooldownMs(ProactiveLevel.STANDARD))
    }

    private val prefs = com.xjtu.toolbox.platform.keyValueStore("pidai_proactive")
    private val now = System.currentTimeMillis()
    private val source = object : ProactiveSource {
        override suspend fun signals() = ProactiveSignals()
        override fun facts() = ChatterFacts()
    }

    private fun old(vararg rows: Pair<String, Any>) {
        prefs.clear()
        for ((key, value) in rows) when (value) {
            is Long -> prefs.putLong(key, value)
            is Int -> prefs.putInt(key, value)
            else -> prefs.putString(key, value.toString())
        }
    }

    @Test
    fun `调课气泡截短后仍按完整摘要定位`() {
        val summary = "高数换教室".repeat(8)
        old("shown_schedule_change" to now - 61 * 60_000L)
        val message = checkNotNull(ProactiveRules.pick(ProactiveSignals(scheduleChange = summary), source))
        assertEquals(summary.take(ProactiveMessage.MAX_CHARS), message.text)
        assertEquals(summary.hashCode(), message.scheduleChangeHash)
    }

    @Test
    fun `旧存档接着用：档位、冷却、划掉次数`() {
        val change = ProactiveSignals(scheduleChange = "高数换教室")
        old("level" to "OFF")
        assertEquals(ProactiveLevel.OFF, ProactiveRules.currentLevel())
        assertEquals(null, ProactiveRules.pick(change, source))

        // 刚冒过正事：全局冷却里不再冒
        old("shown_alert_at" to now - 5 * 60_000L, "shown_any" to now - 5 * 60_000L)
        assertEquals(null, ProactiveRules.pick(change, source)?.takeIf { it.id == "schedule_change" })
        // 一小时前冒过同一件，没划掉过：可以再冒；划掉过两次：冷却变成四小时
        old("shown_schedule_change" to now - 61 * 60_000L)
        assertEquals("schedule_change", ProactiveRules.pick(change, source)?.id)
        old("shown_schedule_change" to now - 61 * 60_000L, "dismiss_schedule_change" to 2)
        assertFalse(ProactiveRules.pick(change, source)?.id == "schedule_change")
    }

    @Test
    fun `缺的数据那条就不触发，不拿默认值编`() {
        old("level" to "LOW")
        assertEquals(null, ProactiveRules.pick(ProactiveSignals(), source))
        assertEquals("class", ProactiveRules.pick(ProactiveSignals(nextCourseName = "高数", minutesToClass = 20), source)?.id)
        assertEquals("校园卡只剩 ¥12.50 了，记得充", ProactiveRules.pick(ProactiveSignals(balance = 12.5), source)?.text)
    }

    @Test
    fun `正在上课和考试当天不闲聊`() {
        old("level" to "STANDARD", "shown_exam" to now)
        assertEquals(ProactiveRules.CHATTER_ID, ProactiveRules.pick(ProactiveSignals(), source)?.id)
        assertEquals(null, ProactiveRules.pick(ProactiveSignals(inClass = true), source))
        // 上午考完，倒计时已经跳过这一场，下午也不闲聊
        val today = kotlinx.datetime.LocalDate(2026, 12, 14)
        val exams = listOf(com.xjtu.toolbox.schedule.ExamItem(courseName = "高数", examDate = "2026-12-14", examTime = "09:00-11:00"))
        assertEquals(null, com.xjtu.toolbox.schedule.ExamCountdown.next(exams, kotlinx.datetime.LocalDateTime(2026, 12, 14, 12, 0)))
        assertTrue(com.xjtu.toolbox.schedule.ExamCountdown.anyOn(exams, today))
        assertEquals(null, ProactiveRules.pick(ProactiveSignals(examToday = true), source))
    }

    @Test
    fun `通知气泡写真实来源，旧存档没有来源时不冒充教务处`() {
        fun text(source: com.xjtu.toolbox.notification.NotificationSource?): String? {
            old("level" to "LOW")
            return ProactiveRules.pick(
                ProactiveSignals(latestNotice = "关于开展第十三届大学生物理学术竞赛的通知", latestNoticeSource = source), this.source,
            )?.text
        }
        assertEquals("物理学院新通知：第十三届大学生物理学术竞赛", text(com.xjtu.toolbox.notification.NotificationSource.PHY))
        assertEquals("学校新通知：第十三届大学生物理学术竞赛", text(null))
    }

    @Test
    fun `没有手机功能的端，闲话不介绍手机功能`() {
        old("combo_hint_shown" to true)
        repeat(300) {
            val line = ProactiveRules.pickOnTap(source) ?: return@repeat
            assertFalse(line.text, line.chatterLineId.orEmpty().startsWith("app_"))
        }
    }
}
