// l10n-ignore-file
package com.xjtu.toolbox.auth

import com.xjtu.toolbox.attendance.AttendanceLogin
import com.xjtu.toolbox.util.isNull
import com.xjtu.toolbox.util.intValue
import com.xjtu.toolbox.util.safeParseJsonObject
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request

/** 考勤（`kq.xjtu.edu.cn`）的站点会话。 */
class AttendanceSession : CasSiteSession("new_attendance", "考勤", mustUseWebVpn = LoginType.ATTENDANCE.followsNetworkByDefault) {

    override fun createLogin(client: OkHttpClient, visitorId: String?, cachedRsaKey: String?): XJTULogin =
        AttendanceLogin(
            session = client,
            visitorId = visitorId,
            cachedRsaKey = cachedRsaKey,
            // 账号类型已知就直接登对应业务站省掉门户三次往返；直连失败 postLogin 会退回门户流程。
            knownAccountType = accountType,
        )

    override suspend fun validateLogin(): Boolean = withContext(Dispatchers.IO) {
        val token = localToken["business_token"] ?: return@withContext false
        val resp = client.newCall(
            Request.Builder()
                .url((localToken[BASE_URL_KEY] ?: AttendanceLogin.BASE_URL) + "/student/home")
                .header(AttendanceLogin.TOKEN_HEADER, token)
                .header(
                    AttendanceLogin.SYSTEM_HEADER,
                    AttendanceLogin.SYSTEM_VALUE,
                )
                .get()
                .build()
        ).execute()
        try {
            if (resp.code != 200) return@withContext false
            val body = resp.body.string()
            if (XJTULogin.isAuthFailureResponse(body)) return@withContext false
            body.safeParseJsonObject().get("code")?.takeIf { !it.isNull }?.intValue == 0
        } finally {
            resp.close()
        }
    }

    companion object {
        /** 站点 key（与其余站点同一个写法，桌面端的 `DesktopAuth.ATTENDANCE_SITE_KEY` 就用它）。 */
        const val SITE_KEY = "new_attendance"

        /** [AttendanceSession.localToken] 里存考勤站点根地址的键。 */
        const val BASE_URL_KEY = SiteRules.ATTENDANCE_BASE
    }
}