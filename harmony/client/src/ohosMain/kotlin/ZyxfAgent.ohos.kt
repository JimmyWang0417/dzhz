package com.xjtu.toolbox.harmony

import com.xjtu.toolbox.agent.ScheduleAgentResult
import com.xjtu.toolbox.zyxf.ZyxfAgentQuery
import com.xjtu.toolbox.zyxf.ZyxfTransfer
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.IO
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonObject

internal suspend fun readAgentZyxf(args: JsonObject): ScheduleAgentResult = withContext(Dispatchers.IO) {
    ZyxfAgentQuery(ZyxfTransfer(campusPublicClient)).query(args, canSave = true)
}
