package com.xjtu.toolbox.home

import com.xjtu.toolbox.home.l10n.HomeStrings
import com.xjtu.toolbox.nav.AppRoute
import kotlinx.datetime.LocalDateTime

/** 搜索结果最上面直接给出的一条。[value] 写在右边；[amount] 为 true 时跟着「隐藏余额和成绩」遮住。 */
internal data class SearchAnswer(
    val route: AppRoute,
    val title: String,
    val value: String? = null,
    val overline: String = "",
    val note: String = "",
    val amount: Boolean = false,
)

/** 哪天几点；学校只给了日期的就只写日期。 */
private fun HomeExam.at(now: LocalDateTime): String = listOfNotNull(
    HomeHero.dateLabel(startAt.date, now.date),
    HomeHero.clock(startAt.hour * 60 + startAt.minute).takeIf { hasClock },
).joinToString(" ")

/** [query] 问的是首页已经有的数据就直接答，不取数；没有数据的不出。 */
internal fun searchAnswers(query: String, home: HomeHost, now: LocalDateTime): List<SearchAnswer> {
    val strings = HomeStrings.current
    return SearchWords.answersFor(query).mapNotNull { kind ->
        when (kind) {
            // 没取到过余额时这里可能是「待验证」这类状态
            SearchWords.Answer.balance -> home.stats[AppRoute.CampusCard.id]?.value?.takeIf { it.startsWith("¥") }?.let {
                SearchAnswer(AppRoute.CampusCard, strings.summaryCardBalance, it, amount = true)
            }
            SearchWords.Answer.week -> home.weekNumber.takeIf { it > 0 }?.let {
                SearchAnswer(AppRoute.SchoolCalendar, strings.searchAnswerWeek, strings.scheduleStatWeek(it))
            }
            // 没有开始时刻的是「正在读取」「还没同步」这类占位
            SearchWords.Answer.next -> home.nextUp?.takeIf { next -> next.startAt?.let { it > now } == true }?.let {
                SearchAnswer(
                    it.route ?: AppRoute.Schedule, it.title, it.eta,
                    overline = strings.searchAnswerNext, note = listOfNotNull(it.timeLabel, it.detail).joinToString(" · "),
                )
            }
            SearchWords.Answer.exam -> home.exam?.let {
                SearchAnswer(
                    AppRoute.Schedule, it.title,
                    overline = strings.summaryNextExam, note = listOfNotNull(it.at(now), it.place).joinToString(" · "),
                )
            }
        }
    }
}
