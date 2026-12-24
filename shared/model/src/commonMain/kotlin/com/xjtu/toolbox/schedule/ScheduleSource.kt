package com.xjtu.toolbox.schedule

import com.xjtu.toolbox.settings.SettingsStore

/**
 * 当前学期课表从哪个系统拉。
 *
 * 教务一次给整学期，任何学期都能查，调停课也合在里面，是默认源。考勤系统是签到设备
 * 实际用的那一份排课，门户把本科、研究生课程合在一起。智慧教室平台按周拉，有研究生反馈比考勤稳。
 *
 * 旧版设置里存的 `"jwapp"`（移动教务，和教务同一个库）已不作课表源，由 [fromKey] 落回默认源。
 */
enum class ScheduleSource(val key: String, val label: String, val summary: String) {
    JWXT(SettingsStore.SCHEDULE_SOURCE_JWXT, "教务系统", "一次拉整学期，含调停课"),
    ATTENDANCE(SettingsStore.SCHEDULE_SOURCE_ATTENDANCE, "考勤系统", "本科、研究生课程合并，只有当前学期"),
    JS(SettingsStore.SCHEDULE_SOURCE_JS, "智慧教室平台", "按周拉，研究生课表可试试，只有当前学期");

    companion object {
        val DEFAULT = JWXT

        fun fromKey(key: String?): ScheduleSource = entries.firstOrNull { it.key == key } ?: DEFAULT

        /** 用户在设置里选的那一个。 */
        fun of(): ScheduleSource = fromKey(SettingsStore().scheduleSource)
    }
}
