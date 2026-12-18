package com.xjtu.toolbox.widget

import com.xjtu.toolbox.util.minuteOfDayText

/** 一条本机记下的刷卡事实（学校那边刷上了，但考勤结果还没结算）。 */
data class LocalSwipe(
    /** 距 00:00 的分钟，用来和课表时间窗比。 */
    val minuteOfDay: Int,
    val location: String = "",
) {
    /** `14:14`，直接画在卡片上。 */
    val clock: String = minuteOfDayText(minuteOfDay)
}
