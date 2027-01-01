package com.xjtu.toolbox.card

import kotlinx.datetime.LocalDate
import kotlinx.datetime.LocalDateTime

/** 从本机流水看出来的吃饭习惯，和今天这两顿有没有刷过卡。 */
data class MealFacts(
    /** 近三周刷过卡的天数，不含今天。 */
    val cardDays: Int,
    /** 其中吃了早饭的天数。 */
    val breakfastDays: Int,
    /** 平时吃晚饭的时刻，一天里的第几分钟；记录太少是 null。 */
    val usualDinner: Int?,
    val hadBreakfast: Boolean,
    val hadDinner: Boolean,
    /** 最近一次刷卡是哪天。 */
    val lastUsed: LocalDate?,
    /** 流水最近一次确认是新的是什么时候；没取过是 null。 */
    val checkedAt: LocalDateTime?,
)
