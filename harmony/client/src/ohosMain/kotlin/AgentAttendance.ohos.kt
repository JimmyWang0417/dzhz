package com.xjtu.toolbox.harmony

import com.xjtu.toolbox.account.KtorAccounts
import com.xjtu.toolbox.agent.AttendanceAgentQuery
import com.xjtu.toolbox.agent.ScheduleAgentResult
import com.xjtu.toolbox.attendance.AppAttendanceSource
import com.xjtu.toolbox.attendance.AttendanceSite
import com.xjtu.toolbox.schedule.ScheduleCacheStore

/** 仅复用首页同一静默考勤源，不接页面的预约、签到或通知回调。 */
internal suspend fun readAgentAttendance(
    accounts: KtorAccounts, epoch: Long, accountId: String, cache: ScheduleCacheStore, limit: Int,
): ScheduleAgentResult = AttendanceAgentQuery.query(
    AppAttendanceSource(AttendanceSite(accounts, epoch, interactive = false)),
    cache, limit,
) { accounts.ownsSession(epoch, accountId) }
