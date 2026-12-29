// l10n-ignore-file
package com.xjtu.toolbox.attendance

import com.xjtu.toolbox.account.KtorAccounts
import com.xjtu.toolbox.auth.CampusSession
import com.xjtu.toolbox.auth.LoginType
import com.xjtu.toolbox.auth.attendanceRead
import kotlinx.coroutines.CancellationException

/** Ktor 端的考勤站点会话封装。 */
actual abstract class AttendanceSite internal constructor(
    actual val siteName: String = LoginType.ATTENDANCE.label,
) {
    internal abstract suspend fun read(endpoint: AttendanceRead, body: String?): Pair<Int, String>
}

internal fun attendanceSite(session: CampusSession, interactive: Boolean = true): AttendanceSite =
    object : AttendanceSite() {
        override suspend fun read(endpoint: AttendanceRead, body: String?): Pair<Int, String> =
            session.attendanceRead(endpoint, body, interactive)
    }

/** 基于 [KtorAccounts] 与会话代次创建考勤站点会话封装。 */
internal fun AttendanceSite(
    accounts: KtorAccounts,
    epoch: Long,
    interactive: Boolean = true,
): AttendanceSite = object : AttendanceSite() {
    override suspend fun read(endpoint: AttendanceRead, body: String?): Pair<Int, String> =
        accounts.withAccount(epoch) { it.attendanceRead(endpoint, body, interactive) }
}

internal actual suspend fun AttendanceSite.readAttendance(
    endpoint: AttendanceRead,
    jsonBody: String?,
): Pair<Int, String> = read(endpoint, jsonBody)

/** 基于 [KtorAccounts] 与会话代次创建带本地刷卡记录的考勤数据源。 */
internal fun KtorAccounts.attendance(
    epoch: Long,
    accountId: String,
    onChanged: () -> Unit = {},
): AttendanceSource = RecordingAttendanceSource(
    AppAttendanceSource(
        object : AttendanceSite() {
            override suspend fun read(endpoint: AttendanceRead, body: String?): Pair<Int, String> =
                withAccount(epoch) { it.attendanceRead(endpoint, body, interactive = true) }
        },
    ),
    identity = {
        if (!ownsSession(epoch, accountId)) throw CancellationException("账号已切换")
        AttendanceOwner(accountId, state.value.active?.accountType == com.xjtu.toolbox.auth.AccountType.POSTGRADUATE)
    },
    onChanged = onChanged,
    publishIfCurrent = { publish ->
        withIdentityLock { if (ownsSession(epoch, accountId)) publish() }
    },
)

/** 基于当前 [CampusSession] 创建带本地刷卡记录的考勤数据源。 */
internal fun CampusSession.attendance(
    accountId: String,
    postgraduate: Boolean,
    isCurrent: () -> Boolean,
    onChanged: () -> Unit = {},
    publishIfCurrent: (() -> Unit) -> Unit = { publish -> if (isCurrent()) publish() },
): AttendanceSource = RecordingAttendanceSource(
    AppAttendanceSource(attendanceSite(this)),
    identity = {
        if (!isCurrent()) throw CancellationException("账号已切换")
        AttendanceOwner(accountId, postgraduate)
    },
    onChanged = onChanged,
    publishIfCurrent = publishIfCurrent,
)
