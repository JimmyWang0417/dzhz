package com.xjtu.toolbox.harmony

import com.xjtu.toolbox.auth.CampusSession
import com.xjtu.toolbox.auth.ReminderSessions
import com.xjtu.toolbox.auth.aesCfb128
import com.xjtu.toolbox.webvpn.CampusWebVpnCodec

internal suspend fun <T> withReminderSession(
    owner: String,
    enabled: () -> Boolean,
    block: suspend (CampusSession) -> T,
): T? = ReminderSessions(CampusWebVpnCodec(::aesCfb128)).read(owner, enabled, block)
