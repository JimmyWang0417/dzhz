package com.xjtu.toolbox.inbox

import com.xjtu.toolbox.notification.NotificationSource
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlinx.datetime.LocalDate

class InboxTitlesTest {
    private val today = LocalDate(2026, 12, 25)
    private val long = "关于公布2026-2027学年第一学期工科数学分析、高等数学、数学物理方程串讲安排的通知"
    private val short = "工科数学分析、高等数学、数学物理方程串讲安排"

    private fun item(category: String, title: String, source: String = "教务处") =
        InboxItem(id = "1", category = category, source = source, title = title)

    @Test
    fun `学校通知和学校推来的消息显示短标题`() {
        assertEquals(short, item(InboxCategories.NOTICE, long).listTitle(today))
        assertEquals(short, item(InboxCategories.school("教务处"), long).listTitle(today))
    }

    @Test
    fun `研究生院的栏目名按存着的来源认出来去掉`() {
        val title = "【U7师生团队】关于公示2026年研究生优秀师生团队国际访学项目立项结果的通知"
        assertEquals("研究生优秀师生团队国际访学项目立项结果公示",
            item(InboxCategories.NOTICE, title, NotificationSource.GS.displayName).listTitle(today))
    }

    @Test
    fun `别人写的帖子标题和待办不动`() {
        listOf(InboxCategories.COMMUNITY, InboxCategories.BULLETIN, InboxCategories.SELF, InboxCategories.LMS)
            .forEach { assertEquals(long, item(it, long).listTitle(today)) }
    }
}
