package com.xjtu.toolbox.home

import com.xjtu.toolbox.util.nowOnCampus
import kotlinx.datetime.LocalTime

/** 按时刻分问好的时段，说什么由界面那边按语言取。 */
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
}

/** 问好分几个时段。[key] 是主题包里换掉这一句用的名字，改了旧主题就认不出来。 */
enum class GreetingPeriod(val key: String) {
    LATE_NIGHT("lateNight"),
    DAWN("dawn"),
    MORNING("morning"),
    FORENOON("forenoon"),
    NOON("noon"),
    SIESTA("siesta"),
    AFTERNOON("afternoon"),
    EVENING("evening"),
    NIGHT("night"),
}
