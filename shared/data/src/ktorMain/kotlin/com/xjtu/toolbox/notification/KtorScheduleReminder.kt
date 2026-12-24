package com.xjtu.toolbox.notification

import com.xjtu.toolbox.auth.portalSchedule

import com.xjtu.toolbox.auth.CampusSession
import com.xjtu.toolbox.auth.CasRequest
import com.xjtu.toolbox.schedule.AlternateSchedules
import com.xjtu.toolbox.schedule.JwxtScheduleCore
import com.xjtu.toolbox.schedule.JwxtScheduleSource
import com.xjtu.toolbox.schedule.MobileScheduleRouter
import com.xjtu.toolbox.schedule.ServedSchedule

/** 只读提醒会话。复用课表解析和来源选择，不写前台的实际来源、调课备注或展示缓存。 */
internal fun CampusSession.reminderTimetable(): JwxtScheduleSource =
    JwxtScheduleCore { url, form, headers -> requestJwxt(CasRequest(url, headers, form), interactive = false) }

internal suspend fun CampusSession.readReminderSchedule(
    owner: String,
    source: JwxtScheduleSource,
    term: String,
): ServedSchedule {
    require(owner.isNotBlank())
    val alternatives = object : AlternateSchedules {
        override suspend fun attendance(userInitiated: Boolean) = portalSchedule(interactive = false)
        override suspend fun classroom(term: String, userInitiated: Boolean) =
            classroomSchedule(term, interactive = false)
    }
    return MobileScheduleRouter.fetch(
        source, term, alternatives, userInitiated = false, isCurrent = { false }, readOnlyOwner = owner,
    )
}
