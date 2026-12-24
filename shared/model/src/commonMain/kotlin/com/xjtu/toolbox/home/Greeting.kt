package com.xjtu.toolbox.home

import com.xjtu.toolbox.util.nowOnCampus
import kotlinx.datetime.LocalTime

/** 按时刻打招呼。 */
object Greeting {

    /** 北京时间的此刻：问候和课表、提醒用同一个钟。 */
    fun now(): LocalTime = nowOnCampus().time

    fun period(time: LocalTime = now()): GreetingPeriod = when (time.hour) {
        in 0..3 -> GreetingPeriod.LATE_NIGHT
        in 4..6 -> GreetingPeriod.DAWN
        in 7..8 -> GreetingPeriod.MORNING
        in 9..10 -> GreetingPeriod.FORENOON
        in 11..12 -> GreetingPeriod.NOON
        13 -> GreetingPeriod.SIESTA
        in 14..17 -> GreetingPeriod.AFTERNOON
        in 18..21 -> GreetingPeriod.EVENING
        else -> GreetingPeriod.NIGHT
    }

    fun of(time: LocalTime = now()): String = period(time).text
}

/** 问好分几个时段。[key] 是主题包里换掉这一句用的名字，改了旧主题就认不出来。 */
enum class GreetingPeriod(val key: String, val text: String) {
    LATE_NIGHT("lateNight", "夜深了"),
    DAWN("dawn", "早安"),
    MORNING("morning", "早上好"),
    FORENOON("forenoon", "上午好"),
    NOON("noon", "中午好"),
    SIESTA("siesta", "午安"),
    AFTERNOON("afternoon", "下午好"),
    EVENING("evening", "晚上好"),
    NIGHT("night", "晚安"),
}
