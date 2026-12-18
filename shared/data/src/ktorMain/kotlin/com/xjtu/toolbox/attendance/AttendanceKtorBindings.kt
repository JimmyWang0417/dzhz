package com.xjtu.toolbox.attendance

import com.xjtu.toolbox.account.KtorAccounts
import com.xjtu.toolbox.auth.AccountType
import com.xjtu.toolbox.auth.LoginType
import kotlinx.coroutines.CancellationException

class AttendanceSite internal constructor(
    private val accounts: KtorAccounts, private val epoch: Long, private val interactive: Boolean = true,
) {
    internal val siteName get() = LoginType.ATTENDANCE.label
    internal suspend fun readAttendance(endpoint: AttendanceRead, body: String?) =
        accounts.withAccount(epoch) { it.attendanceRead(endpoint, body, interactive) }
}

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
