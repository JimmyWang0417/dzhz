package com.xjtu.toolbox.inbox

import com.xjtu.toolbox.auth.LoginType
import com.xjtu.toolbox.auth.SessionManager
import com.xjtu.toolbox.auth.ensureSite
import kotlinx.coroutines.Dispatchers

/** JVM 只提供站点会话和阻塞 IO 调度。 */
class AppInboxSource(
    sessionManager: SessionManager?,
    requeryLibraryBooking: (suspend () -> Unit)? = null,
    requeryHomework: (suspend () -> Unit)? = null,
    silent: Boolean = false,
    publishIfCurrent: (() -> Unit) -> Unit = { it() },
    online: () -> Boolean = { true },
) : InboxSource by SchoolInboxSource(
    connect = { _, interactive ->
        sessionManager?.let {
            SchoolInbox.transport(it.ensureSite(LoginType.YWTB, userInitiated = interactive, silent = !interactive))
        }
    },
    dispatcher = Dispatchers.IO,
    requeryLibraryBooking = requeryLibraryBooking,
    requeryHomework = requeryHomework,
    silent = silent,
    publishIfCurrent = publishIfCurrent,
    online = online,
)
