package com.xjtu.toolbox.agent

import com.xjtu.toolbox.hello.HelloProfile
import com.xjtu.toolbox.profile.StudentFieldLevel
import com.xjtu.toolbox.profile.StudentInfoPrivacy

/** 只读「我的老师」已公开的五个字段，不查询其他学生资料或整份文档。 */
fun advisorContactsFor(profile: HelloProfile?): List<String> {
    if (profile == null) return emptyList()
    fun public(caption: String) = StudentInfoPrivacy.levelOf(caption) == StudentFieldLevel.PUBLIC
    return buildList {
        fun mentor(role: String, name: String, phone: String, office: String = "") {
            if (name.isBlank() || !public("${role}姓名")) return
            val number = phone.takeIf { it.isNotBlank() && public("${role}电话") }
            val room = office.takeIf { it.isNotBlank() && public("${role}办公室") }?.let { "办公室：$it" }
            add("$role：" + listOfNotNull(name, number, room).joinToString("｜"))
        }
        mentor("辅导员", profile.counselorName, profile.counselorPhone, profile.counselorOffice)
        mentor("班主任", profile.classTeacherName, profile.classTeacherPhone)
    }
}

fun advisorContactText(profile: HelloProfile?): String =
    advisorContactsFor(profile).takeIf { it.isNotEmpty() }?.joinToString("\n") ?: ToolReply.empty("advisor_contact")
