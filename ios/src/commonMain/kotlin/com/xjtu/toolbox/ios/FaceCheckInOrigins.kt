package com.xjtu.toolbox.ios

private const val ATTENDANCE = "https://bk-kq.xjtu.edu.cn"

private fun String.under(prefix: String): Boolean {
    if (!startsWith(prefix)) return false
    val path = substringBefore('?').substringBefore('#')
    return '%' !in path && '\\' !in path && path.split('/').none { it == "." || it == ".." }
}

internal fun faceStudentPage(url: String?): Boolean = url?.under("$ATTENDANCE/studenth5/student/") == true

internal fun faceNavigationAllowed(url: String?): Boolean = url != null && (
    url.substringBefore('?').substringBefore('#') in setOf("$ATTENDANCE/student-h5", "$ATTENDANCE/studenth5") ||
        url.under("$ATTENDANCE/studenth5/") || url.under("$ATTENDANCE/sa/auth/cas/") ||
        url.under("https://login.xjtu.edu.cn/") || url.under("https://cas.xjtu.edu.cn/")
    )
