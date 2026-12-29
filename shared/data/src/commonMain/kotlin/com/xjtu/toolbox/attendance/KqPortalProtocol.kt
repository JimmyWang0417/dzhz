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
internal object KqPortalProtocol {
    const val SEMESTER_PATH = "${AttendanceLogin.ROOT}/auth/portal/semester"
    private const val SEMESTER_URL = "https://${AttendanceLogin.HOST}$SEMESTER_PATH"

    suspend fun currentSemester(send: suspend (CasRequest) -> CasResponse): List<PortalTerm> {
        val data = fetchSemester(send) ?: run {
            openSession(send)
            fetchSemester(send)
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
    private suspend fun fetchSemester(send: suspend (CasRequest) -> CasResponse): JsonObject? {
        send(CasRequest(SEMESTER_URL, AttendanceLogin.headers)).casUse { resp ->
            if (resp.code !in 200..299) return null
            val body = resp.casText()
            val json = runCatching { body.safeParseJsonObject() }.getOrNull() ?: return null
            return if (json.codeIsZero()) KqHttp.obj(json.get("data")) else null
        }
    }

    private suspend fun openSession(send: suspend (CasRequest) -> CasResponse) {
        val plain = send(CasRequest(AttendanceLogin.LOGIN_URL)).casUse { casPlainUrl(it.casUrl) }
        if (!plain.isHttps || plain.port != 443 || !plain.host.equals(AttendanceLogin.HOST, true))
            throw IOException(SharedDataStrings.current.kqPortalProtocolInvalidAttendancePortalSignAddress)
        val requestId = plain.casParameter("loginRequestId")
        val ticket = plain.casParameter("ticket")
        if (requestId.isNullOrBlank() || ticket.isNullOrBlank()) throw IOException(SharedDataStrings.current.attendancePortalSsoIncomplete)
        send(AttendanceLogin.exchangeRequest(AttendanceLogin.BASE_URL, requestId, ticket)).casUse { resp ->
            val body = resp.casText()
            val json = runCatching { body.safeParseJsonObject() }.getOrNull()
            if (resp.code !in 200..299 || json?.codeIsZero() != true) throw IOException(SharedDataStrings.current.attendancePortalExchangeFailed(resp.code))
        }
    }

    private fun JsonObject.codeIsZero() = get("code")?.takeIf { !it.isNull }?.let { runCatching { it.intValue }.getOrNull() } == 0
}
