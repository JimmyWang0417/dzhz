package com.xjtu.toolbox.attendance

import com.xjtu.toolbox.auth.SiteSession
import com.xjtu.toolbox.auth.casCall
import com.xjtu.toolbox.auth.casSingleHop
import com.xjtu.toolbox.schedule.PortalTerm
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonObject

object KqPortal {
    suspend fun currentSemester(site: SiteSession): List<PortalTerm> = withContext(Dispatchers.IO) {
        KqPortalProtocol.currentSemester { request ->
            if (request.url == AttendanceLogin.LOGIN_URL) site.client.casCall(request)
            else site.client.casSingleHop(request)
        }
    }

    fun parse(data: JsonObject): List<PortalTerm> = KqPortalProtocol.parse(data)
}
