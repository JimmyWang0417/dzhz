package com.xjtu.toolbox.attendance

import com.xjtu.toolbox.shared.data.l10n.SharedDataStrings
import com.xjtu.toolbox.auth.*
import com.xjtu.toolbox.schedule.PortalTerm
import com.xjtu.toolbox.util.intValue
import com.xjtu.toolbox.util.isNull
import com.xjtu.toolbox.util.safeParseJsonObject
import kotlinx.serialization.json.JsonObject
import kotlinx.io.IOException

/**
 * 考勤门户 kq.xjtu.edu.cn 的本研合并课表（`/sa/auth/portal/semester`）。
 *
 * 门户把本科（bk-kq）、研究生（yjs-kq）两套后端的**当前学期**课表并排返回，不能指定学期；
 * 行字段与业务站课表同名，照门户前端 `portalView.js` 的读法取。
 *
 * 门户认自己的 HttpOnly cookie 会话，不认业务令牌。会话没有或过期时，用考勤站点同一个
 * cookie 存储从门户入口走一轮统一认证（考勤站点刚登录过，免密），在门户回调上换票建立会话。
 *
 */
object KqPortal {
    const val SEMESTER_PATH = "${AttendanceLogin.ROOT}/auth/portal/semester"
    private const val SEMESTER_URL = "https://${AttendanceLogin.HOST}$SEMESTER_PATH"

    suspend fun currentSemester(site: SiteChannel): List<PortalTerm> {
        val data = fetchSemester(site) ?: run {
            openSession(site)
            fetchSemester(site)
        } ?: throw IOException(SharedDataStrings.current.attendancePortalNoTimetable)
        return parse(data)
    }

    /** 本科、研究生两侧里可用的那些；某侧没上线、没开通就不在结果里。 */
    fun parse(data: JsonObject): List<PortalTerm> = listOf("undergraduate", "graduate").mapNotNull { key ->
        val side = KqHttp.obj(data.get(key)) ?: return@mapNotNull null
        if (!KqHttp.bool(side, "available")) return@mapNotNull null
        val payload = KqHttp.obj(side.get("payload")) ?: return@mapNotNull null
        val semester = KqHttp.obj(payload.get("semester")) ?: KqHttp.obj(payload.get("teachingContext"))
            ?: return@mapNotNull null
        PortalTerm(
            scope = KqHttp.str(side, "scope"),
            termCode = TermCodeMapper.termCodeOf(KqHttp.str(semester, "academicYear"), KqHttp.str(semester, "semesterName")),
            rows = KqHttp.rows(payload.get("courses")).mapNotNull(KqTimetableRow::of),
        )
    }

    /** 会话无效时门户会跳去登录页或回非 0 code，都返回 null。 */
    private suspend fun fetchSemester(site: SiteChannel): JsonObject? {
        val reply = site.raw(CasRequest(SEMESTER_URL, AttendanceLogin.headers))
        if (!reply.isSuccessful) return null
        val json = runCatching { reply.text.safeParseJsonObject() }.getOrNull() ?: return null
        return if (json.codeIsZero()) KqHttp.obj(json.get("data")) else null
    }

    private suspend fun openSession(site: SiteChannel) {
        // 只有这一步要跟着统一认证的跳转走完
        val landing = site.send(CasRequest(AttendanceLogin.LOGIN_URL), SiteCall.RAW, followRedirects = true).url
        val plain = casPlainUrl(casUrlOrNull(landing) ?: throw IOException(SharedDataStrings.current.attendancePortalSsoIncomplete))
        // 落地页偶尔是内网 IP；票据只会寄给下面写死的门户地址，这里不挑落地页的主机
        val requestId = plain.casParameter("loginRequestId")
        val ticket = plain.casParameter("ticket")
        if (requestId.isNullOrBlank() || ticket.isNullOrBlank()) throw IOException(SharedDataStrings.current.attendancePortalSsoIncomplete)
        val reply = site.raw(AttendanceLogin.exchangeRequest(AttendanceLogin.BASE_URL, requestId, ticket))
        val json = runCatching { reply.text.safeParseJsonObject() }.getOrNull()
        if (!reply.isSuccessful || json?.codeIsZero() != true) throw IOException(SharedDataStrings.current.attendancePortalExchangeFailed(reply.code))
    }

    private suspend fun SiteChannel.raw(request: CasRequest) = send(request, SiteCall.RAW)

    private fun JsonObject.codeIsZero() = get("code")?.takeIf { !it.isNull }?.let { runCatching { it.intValue }.getOrNull() } == 0
}
