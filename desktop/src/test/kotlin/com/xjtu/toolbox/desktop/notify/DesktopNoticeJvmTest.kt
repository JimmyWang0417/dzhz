package com.xjtu.toolbox.desktop.notify

import com.xjtu.toolbox.nav.AppRoute
import com.xjtu.toolbox.nav.XjtuDeepLink
import com.xjtu.toolbox.notification.ReminderMessage
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

/** 共享层的提醒 → 桌面系统通知：正文拼法、深链方向都要与 `XjtuDeepLink` 对得上。 */
class DesktopNoticeJvmTest {

    @Test
    fun `单行提醒原样走 text，多行拼成一条正文`() {
        val single = ReminderMessage(
            tag = ReminderMessage.GRADE,
            title = "出新成绩了",
            text = "高等数学等 2 门",
            route = AppRoute.JwappScore,
        )
        assertEquals("高等数学等 2 门", single.toDesktopNotice().text)

        val multi = ReminderMessage(
            tag = ReminderMessage.LMS,
            title = "2 份作业快截止了",
            text = "第一行",
            route = AppRoute.Lms(),
            lines = listOf("第一行", "第二行"),
        )
        assertEquals("第一行\n第二行", multi.toDesktopNotice().text, "列表要拼进同一条通知")
    }

    @Test
    fun `路由生成可点回来的深链，没有深链的路由留空`() {
        val score = ReminderMessage(ReminderMessage.GRADE, "出新成绩了", "x", AppRoute.JwappScore)
        assertEquals("xjtu://score", score.toDesktopNotice().launch)

        val notice = ReminderMessage(ReminderMessage.NOTICE, "教务通知", "x", AppRoute.Notification)
        assertEquals("xjtu://notification", notice.toDesktopNotice().launch)

        val settings = ReminderMessage(ReminderMessage.NOTICE, "教务通知", "x", AppRoute.Settings)
        assertNull(settings.toDesktopNotice().launch, "没有深链的路由不该编一个")
    }

    @Test
    fun `学堂单条和汇总消息都能从桌面通知回到学堂且不暴露内部参数`() {
        for (route in listOf(
            AppRoute.Lms(courseId = 41),
            AppRoute.Lms(courseId = 41, activityId = 51),
            AppRoute.Lms(bulletinId = 61),
            AppRoute.Lms(courseId = 41, bulletinId = 61),
            AppRoute.Lms(messages = true),
        )) {
            val message = ReminderMessage(ReminderMessage.LMS_MESSAGE, "思源学堂", "新消息", route)
            val launch = message.toDesktopNotice().sanitized().launch
            assertEquals("xjtu://lms", launch)
            assertEquals(AppRoute.Lms(), XjtuDeepLink.parse(requireNotNull(launch))?.route)
        }
    }

    @Test
    fun `标题与正文过长会被截断，控制字符被清掉`() {
        val message = ReminderMessage(
            tag = ReminderMessage.LMS,
            title = "标".repeat(200),
            text = "正\u0001文".repeat(200),
            route = AppRoute.Lms(),
        )
        val notice = message.toDesktopNotice().sanitized()
        assertEquals(80, notice.title.length)
        assertEquals(240, notice.text.length)
        assertEquals(false, notice.text.contains('\u0001'))
    }
}
