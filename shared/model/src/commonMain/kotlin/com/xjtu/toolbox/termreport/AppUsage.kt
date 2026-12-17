package com.xjtu.toolbox.termreport

import com.xjtu.toolbox.util.DailyCounters
import com.xjtu.toolbox.util.nowOnCampus

/** App 本身的使用：`launch` 回到前台、`hour:<0–23>` 那次的钟点、`open:<路由 id>` 打开了哪个功能。 */
val AppUsage = DailyCounters("app_usage")

fun recordAppLaunch() {
    AppUsage.add("launch")
    AppUsage.add("hour:${nowOnCampus().hour}")
}
