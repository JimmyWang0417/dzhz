package com.xjtu.toolbox.server

import com.xjtu.toolbox.profile.UsualCampus
import com.xjtu.toolbox.agent.APP_GUIDE
import com.xjtu.toolbox.agent.AcademicQueries
import com.xjtu.toolbox.agent.AgentMemory
import com.xjtu.toolbox.agent.AgentToolBase
import com.xjtu.toolbox.agent.AgentToolDeck
import com.xjtu.toolbox.agent.CampusQueries
import com.xjtu.toolbox.agent.FacultyAgentQuery
import com.xjtu.toolbox.agent.ScheduleAgentResult
import com.xjtu.toolbox.agent.ToolApproval
import com.xjtu.toolbox.agent.ToolCallContext
import com.xjtu.toolbox.agent.ToolReply
import com.xjtu.toolbox.agent.agentToolDefinitions
import com.xjtu.toolbox.agent.yellowPageAgentQuery
import com.xjtu.toolbox.calendar.SchoolCalendarSource
import com.xjtu.toolbox.faculty.FacultyApi
import com.xjtu.toolbox.schedule.CustomCourseStore
import com.xjtu.toolbox.schedule.ScheduleCacheStore
import com.xjtu.toolbox.util.AppJson
import com.xjtu.toolbox.yellowpage.YellowPageSource
import kotlinx.coroutines.Dispatchers
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject

/** serve 侧的白名单工具层：只开放 [NAMES] 里的查询，怎么查和安卓、桌面同一份。 */
internal class ServeAgentTools(
    session: ServeSession,
    memory: AgentMemory,
    dataCache: ScheduleCacheStore,
    customCourses: CustomCourseStore,
    calendar: SchoolCalendarSource,
    yellowPage: YellowPageSource,
    faculty: FacultyApi,
) : AgentToolBase(memory, interactive = false, Dispatchers.IO) {
    private val campus = CampusQueries(session.sessionManager, dataCache, customCourses, calendar)
    private val rooms = campus.rooms(usualCampus = { UsualCampus.of(cache = dataCache) })

    private val queries = AcademicQueries(
        schedule = { name, args -> campus.schedule(name, args) },
        grades = { error("not offered") },
        calendar = campus::calendar,
        rooms = { args -> rooms.answer(args).let { ScheduleAgentResult(it.text, it.widget) } },
        yellowPage = { query, category, limit -> yellowPageAgentQuery(yellowPage, query, category, limit) },
        faculty = { args -> FacultyAgentQuery.query(args) { query, limit -> faculty.searchAll(query, limit = limit) } },
        appGuide = { APP_GUIDE },
    )

    /** 这一端真给模型的十件（顺序与 `AgentToolCatalog` 里的一致：那是唯一一份顺序定义，这里只是筛子）。 */
    companion object {
        val NAMES: List<String> = listOf(
            "get_calendar",
            "get_schedule",
            "get_exam_schedule",
            "get_empty_rooms",
            "search_yellow_page",
            "preference",
            "find_faculty",
            "app_guide",
            "search_campus_guide",
            "calculate",
        )
    }

    override val toolDefinitions: String = serveAgentToolDefinitions()

    /** 网页对话没有「等用户点头」这一步：这里唯一的写操作是记偏好，直接记，结果写在回复里。 */
    override fun approvalFor(toolName: String, argsJson: String, context: ToolCallContext): ToolApproval? = null

    override suspend fun run(name: String, args: JsonObject): String = when (name) {
        // 工具表里没画的档回 not_found：模型可能凭旧对话里的记忆调过来（那段历史是在别的端上生成的）
        !in NAMES -> ToolReply.notFound("tool", name)
        "preference" -> memory.handleTool(args)
        else -> answer(queries, name, args)
    }
}

/** 这一端送给模型的工具表：公共的那份按 [ServeAgentTools.NAMES] 裁一刀。 */
internal fun serveAgentToolDefinitions(): String =
    JsonArray(AppJson.parseToJsonElement(agentToolDefinitions(emptySet())).jsonArray.filter {
        AgentToolDeck.nameOf(it.jsonObject) in ServeAgentTools.NAMES
    }).toString()
