package com.xjtu.toolbox.agent

import com.xjtu.toolbox.account.ProvinceCode
import com.xjtu.toolbox.auth.AccountType
import com.xjtu.toolbox.hello.HelloProfile

/**
 * 首条系统提示里的用户画像，各端共用。每段新对话都会发给模型服务商：
 * 不写真实姓名和学号，[studentId] 只在本机用来算入学年和生源地；辅导员、班主任只写名字，电话和办公室用工具查。
 *
 * @param callName 用户选的称呼，空串不写
 * @param campus 常用校区
 * @param term 当前学期，如 `2026-2027-1`
 * @param college 学籍档案里没有学院时用它
 */
fun agentUserProfile(
    callName: String,
    campus: String,
    accountType: AccountType,
    studentId: String,
    term: String?,
    profile: HelloProfile?,
    college: String?,
    thisYear: Int,
): String = buildList<String> {
    val postgraduate = accountType == AccountType.POSTGRADUATE
    fun line(name: String, value: String?) {
        if (!value.isNullOrBlank()) add("- $name：$value")
    }
    if (callName.isNotEmpty()) line("称呼", "「$callName」")
    line("身份", if (postgraduate) "研究生" else "本科生")
    val enrolled = profile?.grade?.takeIf { it > 0 } ?: ProvinceCode.enrollYear(studentId, thisYear)
    line("年级", listOfNotNull(enrolled?.let { "$it 级" }, term?.let { studyStage(it, enrolled, postgraduate) }).joinToString("，"))
    line("生源地", ProvinceCode.of(studentId, thisYear))
    line("学院", profile?.departmentName?.ifBlank { null } ?: college)
    line("书院", profile?.academyName)
    line("专业", profile?.professionName)
    line("班级", profile?.className)
    line("常用校区", campus)
    line("辅导员", profile?.counselorName)
    line("班主任", profile?.classTeacherName)
}.joinToString("\n")

/** 年级和学期算好再写，模型自己从入学年推最容易错在跨年和春季学期。算不出年级时只写学期。 */
private fun studyStage(term: String, enrolled: Int?, postgraduate: Boolean): String {
    val parts = term.split("-")
    val start = parts.getOrNull(0)?.toIntOrNull()
    val number = parts.getOrNull(2)?.toIntOrNull()
    if (enrolled == null || start == null || number == null || start < enrolled) return "当前 $term 学期"
    val year = start - enrolled + 1
    val names = if (postgraduate) listOf("研一", "研二", "研三") else listOf("大一", "大二", "大三", "大四", "大五")
    val half = when (number) { 1 -> "上"; 2 -> "下"; else -> "小学期" }
    return "当前 ${names.getOrElse(year - 1) { "入学第 $year 年" }}$half（$term 学期）"
}
