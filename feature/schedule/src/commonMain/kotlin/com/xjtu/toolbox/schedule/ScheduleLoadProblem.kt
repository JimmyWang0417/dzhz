package com.xjtu.toolbox.schedule

import com.xjtu.toolbox.l10n.UiText
import com.xjtu.toolbox.schedule.l10n.ScheduleStrings

internal data class ScheduleLoadProblem(val messageText: UiText, val loginRequired: Boolean = false) {
    val message: String get() = messageText.resolve()
}

/** 教务取数口暂不可用时，已保存凭据的账号仍可重试登录。空课表也算有效缓存。 */
internal fun offlineScheduleProblem(
    hasCachedCourses: Boolean,
    accountId: String,
    hasCredentials: Boolean,
): ScheduleLoadProblem? = when {
    hasCachedCourses -> null
    accountId.isEmpty() && !hasCredentials -> ScheduleLoadProblem(
        UiText.dynamic { ScheduleStrings.of(it).errLoginRequiredSchedule },
        loginRequired = true,
    )
    else -> ScheduleLoadProblem(UiText.dynamic { ScheduleStrings.of(it).errNoCachedScheduleRetry })
}
