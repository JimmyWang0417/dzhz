package com.xjtu.toolbox.attendance

import android.webkit.PermissionRequest
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import java.net.URI

internal const val FACE_HOST = "bk-kq.xjtu.edu.cn"
internal val faceLoginHosts = setOf("login.xjtu.edu.cn", "cas.xjtu.edu.cn")

private fun secureUri(url: String?): URI? {
    val uri = url?.let { runCatching { URI(it) }.getOrNull() } ?: return null
    val host = uri.host?.lowercase() ?: return null
    if (uri.scheme != "https" || uri.rawAuthority.lowercase() !in setOf(host, "$host:443")) return null
    return uri
}

/** 主框架还需经过学校统一认证。既不将网关当成本科站，也不把非网页链接交给外部应用。 */
internal fun faceNavigationAllowed(url: String?): Boolean {
    val uri = secureUri(url) ?: return false
    return when (uri.host.lowercase()) {
        // AttendanceLogin.Terminal.STUDENT_H5 的认证落地页和学生应用的路径不同。
        FACE_HOST -> uri.rawPath == "/student-h5" || uri.rawPath == "/studenth5" ||
            uri.rawPath.startsWith("/studenth5/") || uri.rawPath.startsWith("/sa/auth/cas/")
        else -> uri.host.lowercase() in faceLoginHosts
    }
}

/** 相机的范围比主框架更窄。登录页和同站的其他业务也不能申请。 */
internal fun faceCameraAllowed(origin: String?, page: String?): Boolean {
    val requester = secureUri(origin) ?: return false
    if (requester.host.lowercase() != FACE_HOST || requester.rawPath !in listOf("", "/") ||
        requester.rawQuery != null || requester.rawFragment != null
    ) return false
    val top = secureUri(page) ?: return false
    return top.host.lowercase() == FACE_HOST && top.rawPath.startsWith("/studenth5/student/") &&
        top.rawPath == top.normalize().rawPath && '%' !in top.rawPath
}

/**
 * 一次网页请求对应一次用户确认。系统权限框打开期间网页可能跳走，迟到的结果不能交给下一次申请。
 * [currentPage] 只在主框架已加载、账号未变且页面仍在前台时返回地址。
 */
internal class FaceCameraRequests(private val currentPage: () -> String?) {
    private var pending: PermissionRequest? = null
    private var waitingForSystem = false
    var confirming by mutableStateOf(false)
        private set
    var used = false
        private set

    private fun trusted(request: PermissionRequest) =
        request.resources.singleOrNull() == PermissionRequest.RESOURCE_VIDEO_CAPTURE &&
            faceCameraAllowed(request.origin?.toString(), currentPage())

    fun request(request: PermissionRequest) {
        if (pending != null || waitingForSystem || !trusted(request)) {
            request.deny()
            return
        }
        pending = request
        confirming = true
    }

    fun confirm(requestAndroidPermission: () -> Unit) {
        val request = pending ?: return
        if (!confirming) return
        if (!trusted(request)) return cancel()
        confirming = false
        waitingForSystem = true
        requestAndroidPermission()
    }

    fun permissionResult(granted: Boolean) {
        if (!waitingForSystem) return
        waitingForSystem = false
        val request = pending ?: return
        pending = null
        if (granted && trusted(request)) {
            used = true
            request.grant(arrayOf(PermissionRequest.RESOURCE_VIDEO_CAPTURE))
        } else request.deny()
    }

    fun cancel() {
        val request = pending ?: return
        pending = null
        confirming = false
        runCatching { request.deny() }
    }

    /** Chromium 自己撤销时，请求已失效，不能再回调 deny。 */
    fun withdrawn(request: PermissionRequest) {
        if (pending !== request) return
        pending = null
        confirming = false
    }
}
