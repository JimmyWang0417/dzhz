package com.xjtu.toolbox.attendance

import com.xjtu.toolbox.account.KtorAccounts
import com.xjtu.toolbox.auth.AccountType
import com.xjtu.toolbox.auth.LoginType
import kotlinx.coroutines.CancellationException

actual abstract class AttendanceSite internal constructor() {
    actual open val siteName: String get() = LoginType.ATTENDANCE.label
    internal abstract suspend fun readAttendanceImpl(endpoint: AttendanceRead, body: String?): Pair<Int, String>
}

internal fun AttendanceSite(
    accounts: KtorAccounts,
    epoch: Long,
    interactive: Boolean = true,
): AttendanceSite = object : AttendanceSite() {
    override suspend fun readAttendanceImpl(endpoint: AttendanceRead, body: String?) =
        accounts.withAccount(epoch) { it.attendanceRead(endpoint, body, interactive) }
}

internal actual suspend fun AttendanceSite.readAttendance(
    endpoint: AttendanceRead,
    jsonBody: String?,
): Pair<Int, String> = readAttendanceImpl(endpoint, jsonBody)

internal fun KtorAccounts.attendance(epoch: Long, accountId: String, onChanged: () -> Unit = {}): AttendanceSource =
    RecordingAttendanceSource(
        AppAttendanceSource(AttendanceSite(this, epoch)),
        identity = {
            if (!ownsSession(epoch, accountId)) throw CancellationException("账号已切换")
            AttendanceOwner(accountId, state.value.active?.accountType == AccountType.POSTGRADUATE)
        },
        onChanged = onChanged,
        publishIfCurrent = { publish ->
            withIdentityLock { if (ownsSession(epoch, accountId)) publish() }
        },
    )
