package com.xjtu.toolbox.auth

import com.xjtu.toolbox.attendance.AttendanceLogin
import com.xjtu.toolbox.attendance.AttendanceRead
import com.xjtu.toolbox.attendance.KqPortalProtocol
import com.xjtu.toolbox.iclassface.IclassfaceLogin
import com.xjtu.toolbox.webvpn.WebVpnCodec
import io.ktor.http.HttpHeaders
import io.ktor.http.Url
import io.ktor.http.encodedPath

/** 仅靠网关主机名无法区分考勤门户、本科/研究生子系统与人脸签到，此处按路径收紧白名单。 */
internal class AttendanceOrigins(vpn: WebVpnCodec) : RestrictedCasOrigins(vpn) {
    override fun acceptsSite(url: Url): Boolean {
        val path = url.encodedPath
        return when (url.host.lowercase()) {
            CampusOAuth.HOST -> path == CampusOAuth.AUTHORIZE_SW
            checkinHost -> path == callback || path == detect || path == checkin
            AttendanceLogin.HOST -> acceptsPortalPath(path)
            AttendanceLogin.UNDERGRAD_HOST, AttendanceLogin.GRADUATE_HOST ->
                AttendanceLogin.isLandingPath(path) || path == AttendanceLogin.EXCHANGE_PATH || path in reads ||
                    (url.host.equals(AttendanceLogin.UNDERGRAD_HOST, ignoreCase = true) &&
                        path.startsWith(AttendanceLogin.ROOT) &&
                        AttendanceRead.isCourseLocation(path.removePrefix(AttendanceLogin.ROOT)))
            else -> false
        }
    }

    private fun acceptsPortalPath(path: String): Boolean =
        path == AttendanceLogin.PORTAL_ENTRY ||
            path == AttendanceLogin.CONTEXT_PATH ||
            path == KqPortalProtocol.SEMESTER_PATH ||
            AttendanceLogin.isLandingPath(path) ||
            path == AttendanceLogin.EXCHANGE_PATH

    override fun canPostSite(url: Url): Boolean {
        val path = url.encodedPath
        return when (url.host.lowercase()) {
            checkinHost -> path == checkin
            AttendanceLogin.HOST -> path == AttendanceLogin.EXCHANGE_PATH
            AttendanceLogin.UNDERGRAD_HOST, AttendanceLogin.GRADUATE_HOST ->
                path == AttendanceLogin.EXCHANGE_PATH || reads[path]?.paged == true
            else -> false
        }
    }

    // Cookie 由隔离客户端自身的容器托管，这里只透传原始协议头。
    override fun header(name: String, value: String): String? = when {
        name.equals(HttpHeaders.Referrer, true) -> super.header(name, value)
        name.equals(HttpHeaders.Accept, true) ||
            name.equals(AttendanceLogin.SYSTEM_HEADER, true) ||
            name.equals(AttendanceLogin.TOKEN_HEADER, true) -> value
        else -> null
    }

    private companion object {
        val checkinHost = Url(IclassfaceLogin.BASE_URL).host
        val checkin = Url(IclassfaceLogin.CHECKIN_URL).encodedPath
        val detect = Url(IclassfaceLogin.FACE_DETECT_URL).encodedPath
        val callback = Url(IclassfaceLogin.LOGIN_URL).let { login ->
            val relay = Url(requireNotNull(login.parameters["redirect_uri"]))
            val target = Url(requireNotNull(relay.parameters["redirect_uri"]))
            require(target.isHttps && target.port == 443 && target.host == checkinHost)
            target.encodedPath
        }
        val reads = AttendanceRead.fixed.associateBy { AttendanceLogin.ROOT + it.path }
    }
}
