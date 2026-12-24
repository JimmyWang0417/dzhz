package com.xjtu.toolbox.attendance

import com.xjtu.toolbox.auth.SiteSession
import com.xjtu.toolbox.auth.casCall
import com.xjtu.toolbox.auth.casSingleHop
import com.xjtu.toolbox.schedule.PortalTerm
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonObject

object KqPortal {
    data class Side(val scope: String, val termCode: String, val rows: List<KqTimetableRow>)

    private fun side(term: PortalTerm) = Side(term.scope, term.termCode, term.rows)

    suspend fun currentSemester(site: SiteSession): List<Side> = withContext(Dispatchers.IO) {
        KqPortalProtocol.currentSemester { request ->
            if (request.url == AttendanceLogin.LOGIN_URL) site.client.casCall(request)
            else site.client.casSingleHop(request)
        }.map(::side)
    }

    fun parse(data: JsonObject): List<Side> = KqPortalProtocol.parse(data).map(::side)
}
