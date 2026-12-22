package com.xjtu.toolbox.harmony

import com.xjtu.toolbox.agent.ScheduleAgentResult
import com.xjtu.toolbox.agent.TextbookAgentQuery
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.IO
import kotlinx.coroutines.withContext

internal suspend fun PhoneScheduleHost.agentTextbooksQuery(course: String?, term: String?): ScheduleAgentResult =
    withContext(Dispatchers.IO) {
        val current = captureSession()
        ScheduleAgentResult(
            TextbookAgentQuery.load(
                course, term, screenCache, studentId,
                source = { source },
                isCurrent = { current() && isLoggedIn },
                online = isOnline(),
            ),
        )
    }
