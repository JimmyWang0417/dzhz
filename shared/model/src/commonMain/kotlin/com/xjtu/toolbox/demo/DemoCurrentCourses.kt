package com.xjtu.toolbox.demo

import com.xjtu.toolbox.schedule.CourseItem
import kotlinx.datetime.LocalDate

internal const val DEMO_CURRENT_TERM = "2026-2027-1"
internal val demoTermStart = LocalDate.parse("2026-09-14")
internal const val DEMO_TERM_WEEKS = 18

// 本地课表快照。同一位教师在各条排课中使用同一个化名。
internal val demoCurrentCourses = listOf(
    CourseItem(
        courseName = "线性代数与解析几何I", teacher = "陆书宜", location = "主楼C-105",
        weekBits = "1110111111111111", dayOfWeek = 2, startSection = 5, endSection = 6,
        courseCode = "MATH298107", courseType = "",
    ),
    CourseItem(
        courseName = "线性代数与解析几何I", teacher = "陆书宜", location = "主楼C-105",
        weekBits = "1101111111111111", dayOfWeek = 4, startSection = 1, endSection = 2,
        courseCode = "MATH298107", courseType = "",
    ),
    CourseItem(
        courseName = "体育-1", teacher = "裴清也", location = "文体中心-羽毛球（1-1）",
        weekBits = "1110111111111111", dayOfWeek = 2, startSection = 3, endSection = 4,
        courseCode = "PHED109050", courseType = "",
    ),
    CourseItem(
        courseName = "国防教育", teacher = "姜闻溪, 罗言秋, 苏雨宁", location = "主楼C-306",
        weekBits = "1110111111111111", dayOfWeek = 2, startSection = 1, endSection = 2,
        courseCode = "MILI100554", courseType = "",
    ),
    CourseItem(
        courseName = "人工智能基础与应用I", teacher = "宋嘉树, 程若棠", location = "西2东-303",
        weekBits = "1101111100000000", dayOfWeek = 4, startSection = 9, endSection = 10,
        courseCode = "CORE100299", courseType = "",
    ),
    CourseItem(
        courseName = "人工智能基础与应用I", teacher = "宋嘉树, 程若棠", location = "西2东-303",
        weekBits = "1110111100000000", dayOfWeek = 1, startSection = 7, endSection = 8,
        courseCode = "CORE100299", courseType = "",
    ),
    CourseItem(
        courseName = "互联网技术与应用", teacher = "魏修远", location = "西2西-307",
        weekBits = "1110111100000000", dayOfWeek = 1, startSection = 9, endSection = 10,
        courseCode = "GNED100627", courseType = "",
    ),
    CourseItem(
        courseName = "程序设计基础", teacher = "沈知微", location = "西2西-305",
        weekBits = "1110111111000000", dayOfWeek = 2, startSection = 7, endSection = 8,
        courseCode = "COMP300205", courseType = "",
    ),
    CourseItem(
        courseName = "程序设计基础", teacher = "沈知微", location = "西2西-305",
        weekBits = "1101111111000000", dayOfWeek = 4, startSection = 5, endSection = 6,
        courseCode = "COMP300205", courseType = "",
    ),
    CourseItem(
        courseName = "高等数学I-1", teacher = "叶承宇", location = "主楼D-205",
        weekBits = "000000000000000100", dayOfWeek = 3, startSection = 7, endSection = 8,
        courseCode = "MATH294107", courseType = "",
    ),
    CourseItem(
        courseName = "高等数学I-1", teacher = "叶承宇, 高望舒", location = "主楼D-205",
        weekBits = "100111111111111000", dayOfWeek = 5, startSection = 1, endSection = 2,
        courseCode = "MATH294107", courseType = "",
    ),
    CourseItem(
        courseName = "高等数学I-1", teacher = "叶承宇, 高望舒", location = "主楼D-205",
        weekBits = "111011111111111100", dayOfWeek = 3, startSection = 3, endSection = 4,
        courseCode = "MATH294107", courseType = "",
    ),
    CourseItem(
        courseName = "高等数学I-1", teacher = "叶承宇, 高望舒", location = "主楼D-205",
        weekBits = "111011111111111100", dayOfWeek = 1, startSection = 5, endSection = 6,
        courseCode = "MATH294107", courseType = "",
    ),
    CourseItem(
        courseName = "通用学术英语", teacher = "方允和", location = "外文楼A-507",
        weekBits = "100101101101111100", dayOfWeek = 4, startSection = 3, endSection = 4,
        courseCode = "ENGL203012", courseType = "",
    ),
    CourseItem(
        courseName = "大学生思想文化素养", teacher = "贺之衡, 温明霁", location = "西2东-412",
        weekBits = "110111111110111100", dayOfWeek = 4, startSection = 7, endSection = 8,
        courseCode = "MLMD101514", courseType = "",
    ),
    CourseItem(
        courseName = "大学生思想文化素养", teacher = "林清晏", location = "西2东-412",
        weekBits = "000000000001000000", dayOfWeek = 4, startSection = 7, endSection = 8,
        courseCode = "MLMD101514", courseType = "",
    ),
)
