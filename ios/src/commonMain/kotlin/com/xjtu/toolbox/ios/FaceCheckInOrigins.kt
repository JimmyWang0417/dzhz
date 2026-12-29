package com.xjtu.toolbox.ios

private const val ATTENDANCE = "bk-kq.xjtu.edu.cn"

/** 只解析考勤和认证用的 HTTPS 地址。显式的 443 是同一来源，用户信息和其他端口不能通过。 */
private fun String?.faceTarget(): Pair<String, String>? {
    if (this == null || !startsWith("https://", ignoreCase = true)) return null
    val address = drop(8).substringBefore('?').substringBefore('#')
    val host = address.substringBefore('/').removeSuffix(":443").lowercase()
    val path = "/" + address.substringAfter('/', "")
    if ('%' in path || '\\' in path || path.split('/').any { it == "." || it == ".." }) return null
    return host to path
}

internal fun faceStudentPage(url: String?): Boolean {
    val (host, path) = url.faceTarget() ?: return false
    return host == ATTENDANCE && path.startsWith("/studenth5/student/")
}

internal fun faceNavigationAllowed(url: String?): Boolean {
    val (host, path) = url.faceTarget() ?: return false
    return when (host) {
        ATTENDANCE -> path == "/student-h5" || path == "/studenth5" ||
            path.startsWith("/studenth5/") || path.startsWith("/sa/auth/cas/")
        "login.xjtu.edu.cn", "cas.xjtu.edu.cn" -> true
        else -> false
    }
}
