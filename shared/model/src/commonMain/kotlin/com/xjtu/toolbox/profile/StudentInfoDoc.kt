package com.xjtu.toolbox.profile

/** 个人档案页要展示的一条 ss 资料字段。 */
data class StudentInfoField(
    val caption: String,
    val code: String,
    val value: String,
    val level: StudentFieldLevel,
)

/**
 * 一个栏目的内容：[rows] 每行是一组字段（基本信息单行，家庭成员/教育经历多行）。
 * 敏感栏目的值也在内存里，但只有系统验证通过后 UI 才展示。
 */
data class StudentInfoPart(
    val title: String,
    val rows: List<List<StudentInfoField>>,
    val restricted: Boolean,
)

/** 一次现取的 ss 基本信息文档。落盘的只有公开级，其余只在内存里活一次。 */
data class StudentInfoDoc(val parts: List<StudentInfoPart>)
