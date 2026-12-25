package com.xjtu.toolbox.judge

import com.xjtu.toolbox.auth.QmsSession
import com.xjtu.toolbox.auth.withSiteLogin
import com.xjtu.toolbox.qms.QmsFakeUpstream
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue
import kotlinx.coroutines.runBlocking

/** 本科评教走 QMS（与安卓同一个平台）：真登录链之后 [QmsJudgeSource] 的取数、卡片口径与一键评教（原在桌面端 `DesktopAuthLibraryJvmTest`，#988 挪到这里）。 */
class QmsJudgeSourceJvmTest {

    @Test
    fun `真登录之后：未评两份、已评一份与卡片口径都对，一键评教后那份从未评里消失`() {
        withSiteLogin(QmsSession()) { site, fake ->
            val source = QmsJudgeSource(site)

            val (unfinished, finished) = runBlocking { source.load() }
            assertEquals(
                listOf(QmsFakeUpstream.RESPONSE_DRAFT_B, QmsFakeUpstream.RESPONSE_DRAFT_A),
                unfinished.map { it.responseId },
            )
            assertEquals(listOf(QmsFakeUpstream.RESPONSE_DONE), finished.map { it.responseId })

            assertEquals(
                listOf(
                    JudgeCard(
                        key = QmsFakeUpstream.RESPONSE_DRAFT_B,
                        course = QmsFakeUpstream.COURSE_B,
                        teacher = "未知教师",
                        tag = "期末评教",
                    ),
                    JudgeCard(
                        key = QmsFakeUpstream.RESPONSE_DRAFT_A,
                        course = QmsFakeUpstream.COURSE_A,
                        teacher = "${QmsFakeUpstream.LECTURER_A1}、${QmsFakeUpstream.LECTURER_A2}",
                        tag = "期末评教",
                    ),
                ),
                unfinished.map { source.card(it) },
            )

            // 一键评教：PUT 一发，之后那份从未评里消失
            runBlocking { source.judge(unfinished.last()) }
            assertEquals(1, fake.qms.submitCalls.get())
            assertEquals(QmsFakeUpstream.RESPONSE_DRAFT_A, fake.qms.submissions.single().first)
            val (after, _) = runBlocking { source.load() }
            assertEquals(listOf(QmsFakeUpstream.RESPONSE_DRAFT_B), after.map { it.responseId })

            assertNotNull(source.undo, "QMS 能撤回（屏上那个按钮据此出现）")
            assertTrue(source.confirmText.contains(QmsJudgeApi.DEFAULT_COMMENT))
        }
    }

    @Test
    fun `未评的没拉到：报错，不说全部评完；已评的没拉到，先给未评的`() {
        withSiteLogin(QmsSession()) { site, fake ->
            fake.qms.failStatus = "DRAFT"
            kotlin.test.assertFailsWith<QmsException> { runBlocking { QmsJudgeSource(site).load() } }

            fake.qms.failStatus = "ENABLED"
            val (unfinished, finished) = runBlocking { QmsJudgeSource(site).load() }
            assertEquals(2, unfinished.size)
            assertTrue(finished.isEmpty())
        }
    }
}
