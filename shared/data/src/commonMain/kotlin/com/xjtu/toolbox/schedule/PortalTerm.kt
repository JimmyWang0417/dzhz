package com.xjtu.toolbox.schedule

import com.xjtu.toolbox.attendance.KqTimetableRow

/** 考勤门户返回的当前学期及其课程表行。 */
internal class PortalTerm(val termCode: String, val rows: List<KqTimetableRow>, val scope: String = "")
