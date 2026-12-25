package com.xjtu.toolbox.agent

/** 工具 → 它访问的后端系统。只用于限流分组。 */
private val toolSites = mapOf(
    "get_schedule" to "schedule",
    "get_exam_schedule" to "schedule",
    "get_calendar" to "schedule",
    "search_school_courses" to "schedule",
    "get_empty_rooms" to "schedule",
    "get_attendance" to "attendance",
    "get_grades" to "grades",
    "get_card_info" to "card",
    "get_notifications" to "notifications",
    "search_yellow_page" to "yellow_page",
    "get_library" to "library",
    "list_zyxf" to "zyxf",
    "read_zyxf_file" to "zyxf",
    "save_file" to "files",
    "get_textbooks" to "textbook",
    "get_coupons" to "coupon",
    "activity" to "ss",
    "get_lms" to "lms",
    "get_lms_activity" to "lms",
    "get_fitness_score" to "fitness",
    "find_faculty" to "faculty",
)

fun agentToolSite(name: String): String? = toolSites[name]
