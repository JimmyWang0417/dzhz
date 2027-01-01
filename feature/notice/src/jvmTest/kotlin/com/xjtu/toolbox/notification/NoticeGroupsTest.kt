package com.xjtu.toolbox.notification

import com.xjtu.toolbox.l10n.ResolvedLanguage
import com.xjtu.toolbox.notice.l10n.NoticeStrings
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlinx.datetime.DateTimeUnit
import kotlinx.datetime.LocalDate
import kotlinx.datetime.minus

class NoticeGroupsTest {
    /** 周五。 */
    private val today = LocalDate(2027, 1, 1)
    private val strings = NoticeStrings.of(ResolvedLanguage.ZH_CN)

    private fun notice(id: String, date: LocalDate, dated: Boolean = true) =
        Notification(id, "https://example.invalid/$id", NotificationSource.JWC, date = date, dated = dated)

    private fun layout(notices: List<Notification>) =
        groupNotices(notices, today).map { group -> group.period to group.notices.map { it.title } }

    @Test fun groupsFollowTheCalendarWeekAndUndatedComesLast() {
        assertEquals(
            listOf(
                NoticePeriod.Day(0) to listOf("今天"),
                NoticePeriod.Day(1) to listOf("昨天", "跟着昨天那条"),
                NoticePeriod.ThisWeek to listOf("周三", "周一"),
                NoticePeriod.LastWeek to listOf("上周日", "上周一"),
                NoticePeriod.Month(LocalDate(2026, 12, 1)) to listOf("上上周日"),
                NoticePeriod.Undated to listOf("没写日期"),
            ),
            layout(
                listOf(
                    notice("没写日期", NoDate, dated = false),
                    notice("今天", today),
                    notice("昨天", LocalDate(2026, 12, 31)),
                    notice("跟着昨天那条", LocalDate(2026, 12, 31), dated = false),
                    notice("周三", LocalDate(2026, 12, 30)),
                    notice("周一", LocalDate(2026, 12, 28)),
                    notice("上周日", LocalDate(2026, 12, 27)),
                    notice("上周一", LocalDate(2026, 12, 21)),
                    notice("上上周日", LocalDate(2026, 12, 20)),
                ),
            ),
        )
    }

    /** 下一页接着上个月的翻，同一个月仍是一组。 */
    @Test fun theNextPageMergesIntoExistingGroups() {
        val first = listOf(notice("a", today), notice("b", LocalDate(2026, 11, 20)))
        val second = listOf(notice("c", LocalDate(2026, 11, 2)), notice("d", LocalDate(2026, 10, 30)))
        assertEquals(
            listOf(
                NoticePeriod.Day(0) to listOf("a"),
                NoticePeriod.Month(LocalDate(2026, 11, 1)) to listOf("b", "c"),
                NoticePeriod.Month(LocalDate(2026, 10, 1)) to listOf("d"),
            ),
            layout(first + second),
        )
    }

    @Test fun titlesNeverRepeatInOneList() {
        val days = (-3..800).map { notice("$it", today.minus(it, DateTimeUnit.DAY)) } + notice("没写日期", NoDate, dated = false)
        val titles = groupNotices(days, today).map { it.period.title(strings) }
        assertEquals(titles.distinct(), titles)
    }
}
