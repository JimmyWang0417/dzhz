package com.xjtu.toolbox.agent

import com.xjtu.toolbox.attendance.WaterType
import com.xjtu.toolbox.score.ScoreCalculator
import com.xjtu.toolbox.util.AppJson
import com.xjtu.toolbox.util.todayOnCampus
import kotlinx.datetime.LocalDate
import kotlinx.serialization.json.*

/** 展示只筛选已有快照，不重新查询，也不接收模型编写的业务数据。 */
internal object AgentWidgetPresentation {
    const val TOOL = "present_result"

    private val kinds = mapOf(
        "get_grades" to "grades", "get_schedule" to "schedule", "add_schedule_event" to "schedule",
        "get_exam_schedule" to "exams", "get_empty_rooms" to "rooms", "get_attendance" to "attendance",
        "get_card_info" to "card", "list_zyxf" to "files", "get_library" to "library",
        "campus_map" to "map", "my_location" to "map",
        "get_notifications" to "notices",
        "get_campus_bus" to "bus", "get_lms_activity" to "attachments",
    )

    private fun arrayProp(description: String, type: String = "string") = buildJsonObject {
        put("type", "array"); put("description", description)
        put("items", buildJsonObject { put("type", type) })
    }

    /** 每类卡片能单独藏掉的字段；不填 fields 就全显示。 */
    private val fieldsOf = mapOf(
        "grades" to listOf("credit", "gpa"),
        "notices" to listOf("source", "date", "why"),
        "schedule" to listOf("time", "location", "teacher"),
        "exams" to listOf("time", "location", "seat"),
        "rooms" to listOf("seats", "slots", "status"),
        "attendance" to listOf("date", "location", "status"),
        "card" to listOf("balance", "summary", "transactions"),
        "files" to listOf("path", "size"),
        "attachments" to listOf("size"),
        "bus" to listOf("route", "plate"),
        "library" to listOf("booking", "summary", "plan"),
        "map" to listOf("here", "caption"),
    )

    /** 各类卡片都认的两项，写在工具定义里；其余的跟着查询结果走，见 [optionsLine]。 */
    private val common = linkedMapOf(
        "rows" to arrayProp("要显示的条目编号，按所给顺序显示。缺省：全部。", "integer"),
        "limit" to agentIntProp("最多展示 1–30 条，默认 12。"),
    )

    /** 某一类卡片认的全部 display 字段。描述会原样进查询结果，只写从名字看不出来的。 */
    fun schema(kind: String): JsonObject {
        val props = LinkedHashMap<String, JsonObject>(common)
        when (kind) {
            "grades" -> {
                props["summary"] = agentEnumProp("GPA 按本次全部课程、选中课程算，或不显示", "all", "selected", "none")
                props["score_min"] = agentPropOf("number", "")
                props["score_max"] = agentPropOf("number", "")
            }
            "schedule" -> props["weekdays"] = arrayProp("1–7", "integer")
            "exams" -> props["include_past"] = agentBoolProp("默认 true")
            "rooms" -> {
                props["view"] = agentEnumProp("课表空闲、此刻状态或两者", "auto", "slots", "status", "both")
                props["sections"] = arrayProp("这些节次都要空闲，并突出显示", "integer")
                props["min_free_sections"] = agentIntProp("")
                props["statuses"] = arrayProp("free/in_use/in_class/unknown")
            }
            "attendance" -> props["statuses"] = arrayProp("normal/late/absence/leave/unknown")
            "card" -> {
                props["view"] = agentEnumProp("汇总和流水要求查询时给了 days", "all", "balance", "summary", "transactions")
                props["direction"] = agentEnumProp("", "all", "expense", "income")
            }
            "files" -> props["kind"] = agentEnumProp("", "all", "files", "folders")
            "library" -> {
                props["view"] = agentEnumProp("平面图、各区域空座或本人预约", "plan", "summary", "booking")
                props["seat_ids"] = arrayProp("在平面图上突出显示")
            }
            "map" -> {
                props["view"] = agentEnumProp("标出地点或按顺序连线", "places", "route")
                props["place_names"] = arrayProp("")
            }
            "notices" -> {
                props["sources"] = arrayProp("")
                props["caption"] = agentStrProp("卡片上方一句总括，最多 120 字")
                props["annotations"] = buildJsonObject {
                    put("type", "array")
                    put("description", "{row,why,level}：why 是值得看的理由，最多 80 字；level 3 必须处理、2 值得一看、1 顺便知道")
                    put("items", buildJsonObject {
                        put("type", "object")
                        put("properties", buildJsonObject {
                            put("row", agentIntProp(""))
                            put("why", agentStrProp(""))
                            put("level", agentIntProp(""))
                        })
                        put("required", buildJsonArray { add("row") }); put("additionalProperties", false)
                    })
                }
            }
        }
        if (kind in setOf("grades", "schedule", "exams", "attendance")) props["courses"] = arrayProp("关键词，匹配任意一项")
        if (kind in setOf("exams", "attendance", "card", "notices")) {
            props["date_from"] = agentStrProp("yyyy-MM-dd，含当天")
            props["date_to"] = agentStrProp("")
        }
        val sorts = when (kind) {
            "grades" -> arrayOf("original", "score_asc", "score_desc", "credit_desc")
            "rooms" -> arrayOf("original", "seats_desc", "free_desc", "people_asc", "name")
            "card" -> arrayOf("original", "date_asc", "date_desc", "amount_desc")
            "files" -> arrayOf("original", "name", "folders_first")
            "attachments" -> arrayOf("original", "name")
            "schedule", "exams", "attendance" -> arrayOf("original", "date_asc", "date_desc")
            "notices" -> arrayOf("original", "date_asc", "date_desc", "priority_desc")
            else -> arrayOf("original")
        }
        props["sort"] = agentEnumProp("", *sorts)
        props["fields"] = arrayProp(fieldsOf.getValue(kind).joinToString("/"))
        return buildJsonObject { put("type", "object"); put("properties", JsonObject(props)); put("additionalProperties", false) }
    }

    private val knownOptions: Set<String> by lazy { fieldsOf.keys.flatMapTo(mutableSetOf()) { schema(it)["properties"]!!.jsonObject.keys } }

    /** 只有实时状态、没有课表的教室卡用不上的字段和取值。 */
    private val slotOnly = setOf("view", "sections", "min_free_sections", "slots", "free_desc")

    private fun kindOf(widget: AgentWidget): String? = when (widget) {
        is PlanWidget, is PostWidget, is ActivityConfirmWidget -> null   // 直接出卡，没有筛选项
        is NoticeWidget -> "notices"
        is GradeWidget -> "grades"; is ScheduleWidget -> "schedule"; is ExamWidget -> "exams"
        is RoomWidget, is LiveRoomWidget -> "rooms"; is AttendanceWidget -> "attendance"
        is CardWidget -> "card"; is ZyxfWidget -> "files"; is LibraryWidget -> "library"; is CampusMapWidget -> "map"
        is BusWidget -> "bus"; is LmsFileWidget -> "attachments"
    }

    /**
     * 跟在查询结果后面的一行：这份结果的卡片还认哪些 display 字段。
     * 十来类卡片的字段全摊在工具定义里，每次请求都带着一大堆无关的；放在这里，模型只看到用得上的。
     */
    fun optionsLine(widgets: List<AgentWidget>): String {
        val widget = widgets.firstOrNull { kindOf(it) != null } ?: return ""
        val hidden = common.keys + if (widget is LiveRoomWidget) slotOnly else emptySet()
        val options = schema(kindOf(widget)!!)["properties"]!!.jsonObject.filterKeys { it !in hidden }.mapNotNull { (name, prop) ->
            val values = (prop.jsonObject["enum"] as? JsonArray)?.map { it.jsonPrimitive.content }?.filter { it !in hidden }
            if (name == "sort" && values == listOf("original")) return@mapNotNull null
            val note = prop.jsonObject["description"]!!.jsonPrimitive.content.split('/').filter { it !in hidden }.joinToString("/")
            val array = prop.jsonObject["type"]!!.jsonPrimitive.content == "array"
            name + (if (array) "[]" else "") + (values?.joinToString("|", "=") ?: "") + if (note.isEmpty()) "" else "（$note）"
        }
        return "\ndisplay_options: " + options.joinToString("; ")
    }

    fun supportsResult(tool: String): Boolean = tool in kinds || agentNavSuggestions(listOf(tool)).isNotEmpty()

    fun queryDefinition(definition: JsonObject): JsonObject {
        val fn = definition["function"] as? JsonObject ?: return definition
        if (!supportsResult(fn["name"]?.jsonPrimitive?.content.orEmpty())) return definition
        val params = fn["parameters"] as? JsonObject ?: return definition
        val props = params["properties"] as? JsonObject ?: return definition
        val parameters = JsonObject(params + ("properties" to JsonObject(props - setOf("show", "display"))))
        return JsonObject(definition + ("function" to JsonObject(fn + ("parameters" to parameters))))
    }

    /** 整段会话固定不变（#748）：result_id 是普通字符串，display 只列通用的两项，执行时再按结果类型校验。 */
    fun toolDefinition() = agentTool(TOOL,
        "把本轮某次查询的结果展示成卡片和页面入口（没有数据卡片的结果只显示入口）；对同一结果再次调用会替换旧卡片。${AgentRunner.DISPLAY_ENDS_TURN}",
        agentParams("result_id" to agentStrProp("查询完成后返回的 result_id。"),
            "display" to buildJsonObject {
                put("type", "object")
                put("description", "筛选、排序已有数据。除下面两项外，还可以用该结果 display_options 里列的字段。")
                put("properties", JsonObject(common))
            }, required = listOf("result_id")))

    /** 按结果的卡片类型规范化 display（将 2.0、"2" 等转成原生整数/布尔），保证校验与 [apply] 看到同一份值。 */
    fun normalize(tool: String, display: JsonObject?): JsonObject? {
        if (display == null) return null
        val kind = kinds[tool] ?: return display
        return AgentSchemaCheck.coerce(schema(kind), display)
    }

    /**
     * display 按该结果的卡片类型校验取值（类型、枚举）。别的类型才有的字段不算错，[apply] 本来就忽略它们，
     * 为此拒掉整次展示只会白费一轮。没有卡片类型的结果不校验。
     */
    fun displayErrors(tool: String, display: JsonObject?): List<String> {
        val kind = kinds[tool] ?: return emptyList()
        val schema = schema(kind)
        val known = (schema["properties"] as? JsonObject)?.keys.orEmpty()
        val normalized = normalize(tool, display) ?: return emptyList()
        return AgentSchemaCheck.errors(schema, JsonObject(normalized.filterKeys { it in known }), "display")
    }

    fun options(args: String): JsonObject? {
        val root = AppJson.parseToJsonElement(args.ifBlank { "{}" }) as? JsonObject ?: error("参数须为对象")
        val value = root["display"] ?: return null
        require(value is JsonObject) { "display 须为对象" }
        return value
    }

    fun catalog(widgets: List<AgentWidget>): String = widgets.joinToString("\n") { w ->
        val labels = when (w) {
            is NoticeWidget -> w.items.map { "${it.title}｜${it.source}｜${it.dateText}" }
            is GradeWidget -> w.grades.map { "${it.courseName}｜${it.term}｜${it.score}" }
            is ScheduleWidget -> w.courses.map { "${it.courseName}｜周${it.dayOfWeek} ${it.startSection}-${it.endSection}节" }
            is ExamWidget -> w.exams.map { "${it.courseName}｜${it.examDate}" }
            is AttendanceWidget -> w.records.map { "${it.courseName}｜${it.date}｜${it.status.displayName}" }
            is RoomWidget -> w.rooms.map { "${it.name}｜课表空闲节次=${it.status.mapIndexedNotNull { i, s -> (i + 1).takeIf { s == 0 } }.joinToString(",")}" }
            is LiveRoomWidget -> w.rooms.map { "${it.name}｜此刻=${statusName(it.status)}｜无节次数据" }
            is CardWidget -> w.transactions.map { "${it.time}｜${it.displayMerchant}｜${it.amount}" }
            is ZyxfWidget -> w.items.map { "${it.name}｜id=${it.id}" }
            is LibraryWidget -> if (w.areas.isNotEmpty()) w.areas.map { "${it.name}｜${it.free}/${it.total}" } else w.seats.map { it.seatId }
            is CampusMapWidget -> w.places
            is PlanWidget -> w.items.map { "${it.date} ${it.start}｜${it.title}" }
            is PostWidget -> listOf("${w.category}｜${w.title}")
            is ActivityConfirmWidget -> listOf("${w.action}｜${w.title}")
            is BusWidget -> w.items.map { "${it.time} ${it.line}｜${it.route}｜余${it.seatsLeft}" }
            is LmsFileWidget -> w.items.map { it.name + if (it.mine) "｜用户提交" else "｜老师发布" }
        }
        val scope = when (w) {
            is LiveRoomWidget -> "snapshot: realtime_only; slots: unavailable; continuous_vacancy: unknown\n"
            is RoomWidget -> "snapshot: timetable; realtime: ${w.liveRooms.isNotEmpty()}\n"
            else -> ""
        }
        scope + labels.mapIndexed { i, s -> "[${i + 1}] ${s.take(160)}" }.joinToString("\n")
    }

    /** 回执描述最终卡片，不能把请求过的字段当作已展示的数据。 */
    fun receipt(widgets: List<AgentWidget>): String = ToolReply.CARD_SHOWN + widgets.joinToString("") { w ->
        when (w) {
            is LiveRoomWidget -> "\ncard_display: rooms; view=status; slots=unavailable; continuous_vacancy=unknown; rows=${minOf(w.rooms.size, w.display.limit)}; 只代表此刻状态"
            is RoomWidget -> {
                val slots = w.display.view in setOf("auto", "slots", "both") && w.display.shows("slots") && w.rooms.any { it.status.isNotEmpty() }
                val live = w.display.view in setOf("status", "both") && w.display.shows("status") && w.liveRooms.isNotEmpty()
                "\ncard_display: rooms; view=${w.display.view}; slots=${if (slots) "shown" else "not_shown"}; realtime=${if (live) "shown" else "not_shown"}; rows=${minOf(w.rooms.size, w.display.limit)}"
            }
            is NoticeWidget -> "\ncard_display: notices; rows=${minOf(w.items.size, w.display.limit)}; fields=${w.display.fields.ifEmpty { listOf("source", "date", "why") }.joinToString(",")}; original_links=clickable"
            is CardWidget -> "\ncard_display: card; view=${w.display.view}; rows=${minOf(w.transactions.size, w.display.limit)}; shown_details_do_not_repeat_in_text"
            else -> ""
        }
    }

    fun apply(widgets: List<AgentWidget>, options: JsonObject?): List<AgentWidget> {
        if (options == null) return widgets
        require(options.keys.all { it in knownOptions }) { "不支持的展示选项：${(options.keys - knownOptions).joinToString()}" }
        return widgets.map { w ->
            val kind = kindOf(w) ?: return@map w
            val supported = schema(kind)["properties"]!!.jsonObject.keys
            val o = Options(JsonObject(options.filterKeys { it in supported }))
            o.validate(kind)
            when (w) {
                is NoticeWidget -> {
                    val notes = options["annotations"]?.let { raw ->
                        require(raw is JsonArray) { "annotations 须为数组" }
                        raw.map { value ->
                            val note = value as? JsonObject ?: error("annotation 须为对象")
                            require(note.keys.all { it in setOf("row", "why", "level") }) { "annotation 仅支持 row/why/level" }
                            val row = note["row"]?.jsonPrimitive?.intOrNull ?: error("annotation.row 须为整数")
                            require(row in 1..w.items.size) { "annotation.row 不存在" }
                            val why = note["why"]?.let { require(it is JsonPrimitive && it.isString) { "why 须为字符串" }; it.content }.orEmpty()
                            require(why.length <= 80) { "why 最多 80 字" }
                            val level = note["level"]?.jsonPrimitive?.intOrNull ?: 1
                            require(level in 1..3) { "level 须为 1–3" }
                            row to w.items[row - 1].copy(why = why, level = level)
                        }.also { require(it.map { pair -> pair.first }.distinct().size == it.size) { "annotations 编号重复" } }.toMap()
                    }.orEmpty()
                    val annotated = w.items.mapIndexed { i, item -> notes[i + 1] ?: item }
                    val sources = o.strings("sources")
                    var rows = o.select(annotated).filter { o.date(it.date) && (sources == null || it.source in sources) }
                    rows = when (o.sort) {
                        "date_asc" -> rows.sortedBy { it.date }; "date_desc" -> rows.sortedByDescending { it.date }
                        "priority_desc" -> rows.sortedByDescending { it.level }; else -> rows
                    }
                    val caption = o.string("caption") ?: w.caption
                    require(caption.length <= 120) { "caption 最多 120 字" }
                    w.copy(items = rows, caption = caption, display = o.display(rows.size).let { if ("limit" in options) it else it.copy(limit = 6) })
                }
                is GradeWidget -> {
                    var selected = o.select(w.grades).filter { o.course(it.courseName) &&
                        o.numberRange(it.score.toDoubleOrNull(), "score_min", "score_max") }
                    selected = when (o.sort) {
                        "score_asc" -> selected.sortedBy { it.score.toDoubleOrNull() ?: Double.POSITIVE_INFINITY }
                        "score_desc" -> selected.sortedByDescending { it.score.toDoubleOrNull() ?: Double.NEGATIVE_INFINITY }
                        "credit_desc" -> selected.sortedByDescending { it.coursePoint }
                        else -> selected
                    }
                    val summary = o.enum("summary", setOf("all", "selected", "none"), "all")
                    val scope = if (summary == "selected") selected else w.grades
                    val (sum, credit) = ScoreCalculator.accumulate(scope.asSequence().map {
                        ScoreCalculator.calculateOneCourseContribution(it.score, it.coursePoint, it.gpa)
                    })
                    w.copy(grades = selected, gpa = if (summary != "none" && credit > 0) sum / credit else null,
                        totalPoints = if (summary == "none") 0.0 else credit,
                        display = o.display(selected.size, summary = summary))
                }
                is ScheduleWidget -> {
                    val weekdays = o.ints("weekdays", 1..7)
                    var rows = o.select(w.courses).filter { o.course(it.courseName, it.courseCode) && (weekdays == null || it.dayOfWeek in weekdays) }
                    if (o.sort.startsWith("date_")) rows = rows.sortedWith(compareBy({ it.dayOfWeek }, { it.startSection })).let { if (o.sort == "date_desc") it.reversed() else it }
                    w.copy(courses = rows, display = o.display(rows.size))
                }
                is ExamWidget -> {
                    var rows = o.select(w.exams).filter { o.course(it.courseName, it.courseCode) && o.date(it.examDate) &&
                        (o.bool("include_past", true) || it.examDate.take(10) >= todayOnCampus().toString()) }
                    if (o.sort.startsWith("date_")) rows = rows.sortedBy { it.examDate + it.examTime }.let { if (o.sort == "date_desc") it.reversed() else it }
                    w.copy(exams = rows, display = o.display(rows.size))
                }
                is AttendanceWidget -> {
                    val statuses = o.strings("statuses")
                    var rows = o.select(w.records).filter { o.course(it.courseName, it.courseCode) && o.date(it.date) &&
                        (statuses == null || statuses.any { s -> s.equals(it.status.name, true) || s == it.status.displayName }) }
                    if (o.sort.startsWith("date_")) rows = rows.sortedBy { it.date + it.startTime.toString().padStart(2, '0') }.let { if (o.sort == "date_desc") it.reversed() else it }
                    w.copy(records = rows, display = o.display(rows.size))
                }
                is RoomWidget -> {
                    val sections = o.ints("sections", 1..11) ?: w.display.sections
                    val statuses = o.strings("statuses")
                    require(statuses == null || w.liveRooms.isNotEmpty()) { "实时状态筛选请查询 view=status/both" }
                    require(o.sort != "people_asc" || w.liveRooms.isNotEmpty()) { "people_asc 排序请查询 view=both" }
                    val minimum = o.int("min_free_sections", 1..11, 1)
                    var rows = o.select(w.rooms).filter { r -> sections.all { r.status.getOrNull(it - 1) == 0 } &&
                        longestFree(r.status) >= minimum && (statuses == null || w.liveRooms.firstOrNull { it.name == r.name }?.let { statusName(it.status) in statuses } == true) }
                    rows = when (o.sort) {
                        "seats_desc" -> rows.sortedByDescending { it.size }
                        "free_desc" -> rows.sortedByDescending { longestFree(it.status) }
                        "people_asc" -> rows.sortedBy { r -> w.liveRooms.firstOrNull { it.name == r.name }?.people ?: Int.MAX_VALUE }
                        "name" -> rows.sortedBy { it.name }; else -> rows
                    }
                    val view = o.enum("view", setOf("auto", "slots", "status", "both"), w.display.view.takeIf { it in setOf("slots", "status", "both") } ?: "slots")
                    // 没有实时数据时始终标明课表语义，不把课表空闲伪装成此刻无人。
                    w.copy(rooms = rows, display = o.display(rows.size, view = if (view == "status" && w.liveRooms.isEmpty()) "slots" else view, sections = sections))
                }
                is LiveRoomWidget -> {
                    require(o.ints("sections", 1..11) == null && "min_free_sections" !in options) { "节次数据请查询 view=slots/both" }
                    require(o.string("view") !in setOf("slots", "both")) { "节次数据请查询 view=slots/both" }
                    require(o.strings("fields")?.contains("slots") != true) { "slots 字段请查询 view=slots/both" }
                    require(o.sort != "free_desc") { "free_desc 排序请查询 view=slots/both" }
                    val statuses = o.strings("statuses")
                    var rows = o.select(w.rooms).filter { statuses == null || statusName(it.status) in statuses }
                    rows = when (o.sort) { "seats_desc" -> rows.sortedByDescending { it.seats }; "people_asc" -> rows.sortedBy { it.people }; "name" -> rows.sortedBy { it.name }; else -> rows }
                    w.copy(rooms = rows, display = o.display(rows.size, view = "status"))
                }
                is CardWidget -> {
                    val view = o.enum("view", setOf("all", "balance", "summary", "transactions"), "all")
                    require(view !in setOf("summary", "transactions") || w.transactionsLoaded) { "尚未查询流水，请调用 get_card_info 并指定 days" }
                    val direction = o.enum("direction", setOf("all", "expense", "income"), "all")
                    var rows = o.select(w.transactions).filter { o.date(it.time) && when (direction) { "expense" -> it.amount < 0; "income" -> it.amount > 0; else -> true } }
                    rows = when (o.sort) { "date_asc" -> rows.sortedBy { it.time }; "date_desc" -> rows.sortedByDescending { it.time }; "amount_desc" -> rows.sortedByDescending { kotlin.math.abs(it.amount) }; else -> rows }
                    w.copy(transactions = rows, spend = rows.filter { it.amount < 0 }.sumOf { -it.amount }, income = rows.filter { it.amount > 0 }.sumOf { it.amount }, display = o.display(rows.size, view = view))
                }
                is BusWidget -> {
                    val rows = o.select(w.items)
                    w.copy(items = rows, display = o.display(rows.size))
                }
                is LmsFileWidget -> {
                    var rows = o.select(w.items)
                    if (o.sort == "name") rows = rows.sortedBy { it.name }
                    w.copy(items = rows, display = o.display(rows.size))
                }
                is ZyxfWidget -> {
                    val kind = o.enum("kind", setOf("all", "files", "folders"), "all")
                    var rows = o.select(w.items).filter { kind == "all" || it.isFolder == (kind == "folders") }
                    rows = when (o.sort) { "name" -> rows.sortedBy { it.name }; "folders_first" -> rows.sortedByDescending { it.isFolder }; else -> rows }
                    w.copy(items = rows, display = o.display(rows.size))
                }
                is LibraryWidget -> {
                    val ids = o.strings("seat_ids") ?: if (w.areas.isEmpty() && "rows" in options) o.select(w.seats).map { it.seatId } else emptyList()
                    require(ids.all { id -> w.seats.any { it.seatId == id } }) { "seat_ids 包含不存在的座位" }
                    val view = o.enum("view", setOf("plan", "summary", "booking"), w.display.view.takeIf { it in setOf("plan", "summary", "booking") } ?: "plan")
                    require(view != "booking" || w.booking != null) { "本次查询未取得预约状态" }
                    val areas = if (w.areas.isEmpty()) w.areas else o.select(w.areas)
                    w.copy(areas = areas, highlightedSeats = ids, display = o.display(w.seats.size, view = view))
                }
                is PlanWidget, is PostWidget, is ActivityConfirmWidget -> w
                is CampusMapWidget -> {
                    val names = o.strings("place_names")
                    require(names == null || names.all { it in w.places }) { "place_names 只能选择本次结果已有地点" }
                    val places = names ?: o.select(w.places)
                    val route = o.enum("view", setOf("places", "route"), if (w.route) "route" else "places") == "route"
                    w.copy(places = places.take(o.limit), route = route,
                        caption = if (places != w.places || !o.shows("caption")) "" else w.caption,
                        here = w.here.takeIf { o.shows("here") }, display = o.display(places.size))
                }
            }
        }
    }

    internal fun longestFree(slots: List<Int>): Int {
        var run = 0; var longest = 0
        slots.forEach { run = if (it == 0) run + 1 else 0; longest = maxOf(longest, run) }
        return longest
    }

    private fun statusName(status: Int) = when (status) { 2 -> "free"; 1 -> "in_use"; 3 -> "in_class"; else -> "unknown" }

    private class Options(private val json: JsonObject) {
        val limit = int("limit", 1..30, 12)
        val sort = string("sort") ?: "original"
        init {
            strings("fields")?.let { require(it.isNotEmpty()) { "fields 须至少包含一个字段；不传表示全部" } }
        }
        fun validate(kind: String) {
            val properties = schema(kind)["properties"]!!.jsonObject
            val sorts = properties["sort"]!!.jsonObject["enum"]!!.jsonArray.map { it.jsonPrimitive.content }
            require(sort in sorts) { "该卡片排序可选 ${sorts.joinToString()}" }
            val allowedFields = fieldsOf.getValue(kind)
            strings("fields")?.let { require(it.all { field -> field in allowedFields }) { "该卡片字段可选 ${allowedFields.joinToString()}" } }
            if ("date_from" in json || "date_to" in json) date("")
            strings("statuses")?.let { statuses ->
                val allowed = if (kind == "rooms") setOf("free", "in_use", "in_class", "unknown") else
                    WaterType.entries.flatMap { listOf(it.name.lowercase(), it.displayName) }.toSet()
                require(statuses.all { it.lowercase() in allowed }) { "状态可选 ${allowed.joinToString()}" }
            }
        }
        fun string(key: String): String? = json[key]?.let { require(it is JsonPrimitive && it.isString) { "$key 须为字符串" }; it.content }
        fun bool(key: String, default: Boolean): Boolean = json[key]?.let { (it as? JsonPrimitive)?.booleanOrNull ?: error("$key 须为布尔值") } ?: default
        fun int(key: String, range: IntRange, default: Int): Int = json[key]?.let { (it as? JsonPrimitive)?.intOrNull?.also { n -> require(n in range) { "$key 超出范围 $range" } } ?: error("$key 须为整数") } ?: default
        fun strings(key: String): List<String>? = json[key]?.let { value -> require(value is JsonArray) { "$key 须为数组" }; value.map { require(it is JsonPrimitive && it.isString) { "$key 须为字符串数组" }; it.content }.distinct() }
        fun ints(key: String, range: IntRange): List<Int>? = json[key]?.let { value -> require(value is JsonArray) { "$key 须为数组" }; value.map { (it as? JsonPrimitive)?.intOrNull?.also { n -> require(n in range) { "$key 超出范围 $range" } } ?: error("$key 须为整数数组") }.distinct() }
        fun enum(key: String, values: Set<String>, default: String): String = (string(key) ?: default).also { require(it in values) { "$key 可选 ${values.joinToString()}" } }
        fun <T> select(rows: List<T>): List<T> = ints("rows", 1..maxOf(1, rows.size))?.map { require(it <= rows.size) { "条目编号不存在" }; rows[it - 1] } ?: rows
        fun course(vararg names: String): Boolean = strings("courses")?.let { terms -> terms.any { term -> names.any { it.contains(term, ignoreCase = true) } } } ?: true
        fun shows(field: String) = strings("fields")?.let { field in it } ?: true
        fun date(raw: String): Boolean {
            val from = string("date_from")?.let { LocalDate.parse(it) }
            val to = string("date_to")?.let { LocalDate.parse(it) }
            require(from == null || to == null || from <= to) { "起始日期晚于结束日期" }
            if (from == null && to == null) return true
            val d = runCatching { LocalDate.parse(raw.take(10)) }.getOrNull() ?: return false
            return (from == null || d >= from) && (to == null || d <= to)
        }
        fun numberRange(n: Double?, min: String, max: String): Boolean {
            fun number(k: String) = json[k]?.let { (it as? JsonPrimitive)?.doubleOrNull?.takeIf { v -> v.isFinite() } ?: error("$k 须为有限数值") }
            val lo = number(min); val hi = number(max)
            require(lo == null || hi == null || lo <= hi) { "下限大于上限" }
            return (lo == null && hi == null) || (n != null && (lo == null || n >= lo) && (hi == null || n <= hi))
        }
        fun display(count: Int, view: String = "auto", summary: String = "all", sections: List<Int> = emptyList()) =
            WidgetDisplay(view, strings("fields").orEmpty(), sections, summary, count, limit)
    }
}
