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

/** 只读取数、卡片经 `emitWidget` 记的：可以同一轮并行（不同站点同时跑，同一站点仍串行）。 */
val AGENT_PARALLEL_READS: Set<String> = setOf(
    "get_calendar", "get_schedule", "get_exam_schedule", "search_school_courses", "get_empty_rooms",
    "get_attendance", "get_grades", "get_card_info", "get_notifications", "search_yellow_page",
    "find_faculty", "get_library", "list_zyxf", "read_zyxf_file", "get_textbooks", "get_coupons",
    "get_lms", "get_lms_activity", "get_fitness_score", "calculate", "app_guide", "search_campus_guide",
    "read_current_page",
)

/**
 * 交回外部来源内容的工具：通知正文、学辅文件、思源作业说明与附件、活动正文、当前页文字（含内置浏览器网页）、
 * 教师简介。循环给它们的结果加定界，见 [AgentTools.isExternalSource]。
 */
val AGENT_EXTERNAL_SOURCES: Set<String> = setOf(
    "get_notifications", "list_zyxf", "read_zyxf_file", "get_lms", "get_lms_activity", "activity",
    "read_current_page", "find_faculty",
)
