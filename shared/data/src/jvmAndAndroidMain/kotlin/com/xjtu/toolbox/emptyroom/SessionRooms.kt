package com.xjtu.toolbox.emptyroom

import com.xjtu.toolbox.auth.JsSession
import com.xjtu.toolbox.auth.LoginType
import com.xjtu.toolbox.auth.SessionManager
import com.xjtu.toolbox.auth.ensureSite
import com.xjtu.toolbox.shared.data.l10n.SharedDataStrings

/** 安卓、桌面、网页服务端的空闲教室。没登录时只有公开课表能用，另外两档说明原因。 */
fun AppEmptyRoomSource(sessionManager: SessionManager?, store: EmptyRoomStore? = null): AppEmptyRoomSource =
    AppEmptyRoomSource(
        timetable = publicRoomSource(store),
        store = store,
        openLive = {
            val manager = sessionManager?.takeIf { it.getSiteOrNull(JsSession.SITE_KEY) != null }
                ?: throw RuntimeException(SharedDataStrings.current.emptyroomLiveUnavailableFallback)
            if (manager.credentials == null) throw RuntimeException(SharedDataStrings.current.emptyroomLiveRequiresLogin)
            manager.ensureSite(JsSession.SITE_KEY, userInitiated = true)
        },
        openJwxt = {
            val manager = sessionManager ?: throw RuntimeException(SharedDataStrings.current.emptyroomDirectUnavailableCdn)
            if (manager.credentials == null) throw RuntimeException(SharedDataStrings.current.emptyroomDirectRequiresLoginCdn)
            manager.ensureSite(LoginType.JWXT, userInitiated = true)
        },
    )
