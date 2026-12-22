package com.xjtu.toolbox.harmony

import com.xjtu.toolbox.agent.FacultyAgentQuery
import com.xjtu.toolbox.faculty.FacultyDirectSource
import com.xjtu.toolbox.faculty.FacultyKtor
import kotlinx.serialization.json.JsonObject

/** 与教师主页共用匿名传输和列表检索，不加载头像或访问结果中的外部主页。 */
internal suspend fun readAgentFaculty(args: JsonObject): String =
    FacultyAgentQuery.query(args) { request, count ->
        val transport = FacultyKtor(campusPublicClient.engine)
        try {
            FacultyDirectSource(transport).searchAll(request, count)
        } finally {
            transport.close()
        }
    }
