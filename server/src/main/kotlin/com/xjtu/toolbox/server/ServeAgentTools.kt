package com.xjtu.toolbox.server

import com.xjtu.toolbox.agent.AgentMemory
import com.xjtu.toolbox.agent.CampusAgentTools
import com.xjtu.toolbox.agent.ToolReply
import com.xjtu.toolbox.agent.agentCalculate
import com.xjtu.toolbox.agent.APP_GUIDE
import com.xjtu.toolbox.agent.campusGuideText
import com.xjtu.toolbox.agent.agentToolDefinitions
import com.xjtu.toolbox.agent.argInt
import com.xjtu.toolbox.agent.argStr
import com.xjtu.toolbox.calendar.SchoolCalendarSource
import com.xjtu.toolbox.faculty.FacultyApi
import com.xjtu.toolbox.schedule.CustomCourseStore
import com.xjtu.toolbox.schedule.ScheduleCacheStore
import com.xjtu.toolbox.util.AppJson
import com.xjtu.toolbox.yellowpage.YellowPageSource
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
/** serve 侧的白名单工具层 */
internal class ServeAgentTools(
    private val session: ServeSession,
    memory: AgentMemory,
    override val dataCache: ScheduleCacheStore,
    override val customCourses: CustomCourseStore,
    override val calendar: SchoolCalendarSource,
    private val yellowPage: YellowPageSource,
    faculty: FacultyApi,
) : CampusAgentTools(memory, faculty) {
    override val sessionManager get() = session.sessionManager
    override fun yellowPage() = yellowPage

    /** 这一端真给模型的十件（顺序与 `:core` 那份目录里的顺序一致 —— 那一份是唯一一份顺序定义，这里只是筛子）。 */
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

    /** 限流分组键：同一个后端系统的两次调用之间要隔开一点，别连着猛打学校服务器。 */
    override fun rateLimitKeyOf(toolName: String): String? = when (toolName) {
        "get_calendar", "get_schedule", "get_exam_schedule", "get_empty_rooms" -> "schedule"
        "search_yellow_page" -> "yellow_page"
        "find_faculty" -> "faculty"
        else -> null
    }

    override suspend fun execute(name: String, argsJson: String): String = withContext(Dispatchers.IO) {
        val args = runCatching { AppJson.parseToJsonElement(argsJson).jsonObject }
            .getOrDefault(JsonObject(emptyMap()))

        when (name) {
            // 当前时间、节次、教学周和校历本是同一件事，合成一个工具
            "get_calendar" -> getCurrentTime() + "\n\n" + getSchoolCalendar(args.argStr("term"))
            "get_schedule" -> getSchedule(args.argStr("date"), args.argStr("term"))
            "get_exam_schedule" -> getExamSchedule()
            "get_empty_rooms" -> com.xjtu.toolbox.agent.agentRoomRequest(args).let { request ->
                if (request.room != null) roomStayReply(request.room!!, args.argStr("campus"), request.until)
                else getEmptyRooms(
                    campus = args.argStr("campus"), building = args.argStr("building"),
                    section = args.argInt("section"), date = args.argStr("date"),
                    view = request.view, sections = request.sections, minimum = request.minimum, from = args.argStr("from"),
                    until = request.until,
                )
            }
            "search_yellow_page" -> searchYellowPage(
                query = args.argStr("query"),
                category = args.argStr("category"),
                limit = args.argInt("limit") ?: 10,
            )
            "preference" -> memory.handleTool(args)
            "find_faculty" -> findFaculty(
                name = args.argStr("name") ?: "",
                college = args.argStr("college"),
                limit = args.argInt("limit") ?: 3,
            )
            "app_guide" -> APP_GUIDE
            "search_campus_guide" -> campusGuideText(args.argStr("query"), args.argStr("section"), args.argInt("limit"))
            "calculate" -> agentCalculate(args.argStr("expression") ?: "")
            // 工具表里没画的档回 not_found：模型可能凭旧对话里的记忆调过来（那段历史是在别的端上生成的）
            else -> ToolReply.notFound("tool", name)
        }
    }
}

/** 这一端送给模型的工具表：`:core` 那份描述表按 [ServeAgentTools.NAMES] 裁一刀。 */
internal fun serveAgentToolDefinitions(): String {
    val drawn = (AppJson.parseToJsonElement(agentToolDefinitions(emptySet())) as JsonArray)
        .filter { element ->
            element.jsonObject["function"]?.jsonObject?.get("name")?.jsonPrimitive?.content in ServeAgentTools.NAMES
        }
    return JsonArray(drawn).toString()
}
