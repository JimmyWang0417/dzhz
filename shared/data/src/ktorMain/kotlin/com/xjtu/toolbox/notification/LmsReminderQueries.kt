// l10n-ignore-file
package com.xjtu.toolbox.notification

import com.xjtu.toolbox.auth.AuthExpiredException
import com.xjtu.toolbox.auth.CampusSession
import com.xjtu.toolbox.auth.requestLms
import com.xjtu.toolbox.lms.LMS_SITE_URL
import com.xjtu.toolbox.lms.LMS_TODOS_PATH
import com.xjtu.toolbox.lms.LmsIndexProfile
import com.xjtu.toolbox.lms.LmsCourseCatalog
import com.xjtu.toolbox.lms.LmsMessageApi
import com.xjtu.toolbox.lms.parseLmsResponse
import com.xjtu.toolbox.lms.parseLmsTodos
import com.xjtu.toolbox.util.safeIntOrNull

/** 只复用学堂的 GET 端点；后台不拉起验证，不发已读回执。 */
private suspend fun CampusSession.reminderLmsRead(path: String) = parseLmsResponse(
    requestLms("$LMS_SITE_URL/$path", body = null, interactive = false),
    expired = { throw AuthExpiredException("思源学堂") },
    invalid = { error(it) },
)

internal suspend fun CampusSession.reminderLmsTodos() = parseLmsTodos(reminderLmsRead(LMS_TODOS_PATH))

internal suspend fun CampusSession.reminderCompletedHomework(courseId: Int) =
    LmsCourseCatalog { reminderLmsRead(it) }.completedHomework(courseId)

internal suspend fun CampusSession.reminderLmsNotifications(offset: Int, enabled: () -> Boolean) = LmsMessageApi(
    read = { reminderLmsRead(it) },
    user = { reminderLmsRead(LmsIndexProfile.PROFILE)["id"].safeIntOrNull() },
    organization = { null },
    post = { error("后台检查不能发送已读回执") },
).notifications(offset, enabled = enabled)
