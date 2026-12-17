package com.xjtu.toolbox.auth

import com.xjtu.toolbox.util.isNull
import com.xjtu.toolbox.util.safeParseJsonObject
import com.xjtu.toolbox.util.stringValue
import kotlinx.coroutines.CancellationException
import kotlin.time.Clock

/** 电子凭证从自己的 Login.jsp 发起 CAS OAuth，才能在回调时兑换 code。 */
class DzpzLogin(
    session: CasClient? = null,
    visitorId: String? = null,
    cachedRsaKey: String? = null,
) : XJTULogin(DZPZ_LOGIN_ENTRY, session, visitorId, cachedRsaKey) {
    var userId: String? = null
        private set

    override fun postLogin(response: CasResponse) {
        userId = findLoginId(response) ?: fetchUserId()
        if (userId != null) return

        // APK 的第二轮 OAuth 复用 CAS 的 TGC，并重新种下 redirect_uri cookie。
        userId = try {
            client.casCall(CasRequest(DZPZ_LOGIN_ENTRY)).casUse(::findLoginId) ?: fetchUserId()
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            null
        }
        checkNotNull(userId) { "登录失败：无法获取用户 OA ID (loginidweaver)" }
    }

    private fun findLoginId(response: CasResponse): String? =
        response.casHeaders("Set-Cookie").firstNotNullOfOrNull { header ->
            loginCookie.find(header)?.groupValues?.get(1)
        } ?: client.casCookieValue(BASE_URL, "loginidweaver")
          ?: client.casCookieValue(DZPZ_LOGIN_ENTRY, "loginidweaver")

    private fun fetchUserId(): String? = try {
        client.casCall(userInfoRequest()).casUse { response -> parseUserId(response.casText()) }
    } catch (e: CancellationException) {
        throw e
    } catch (_: Exception) {
        null
    }

    companion object {
        internal const val HOST = "dzpz.xjtu.edu.cn"
        const val BASE_URL = "https://$HOST"
        const val DZPZ_LOGIN_ENTRY = "$BASE_URL/login/Login.jsp"
        const val OS_INFO_URL = "$BASE_URL/api/system/info/getOSinfo"

        internal fun isLoginEntry(url: CasUrl): Boolean {
            val plain = casPlainUrl(url)
            return plain.host.equals(HOST, ignoreCase = true) && plain.casEncodedPath == "/login/Login.jsp"
        }

        private val loginCookie = Regex("""(?:^|;\s*)loginidweaver=([^;]+)""")

        internal fun userInfoRequest() = CasRequest(
            "$OS_INFO_URL?__random__=${Clock.System.now().toEpochMilliseconds()}",
            headers = mapOf("Referer" to "$BASE_URL/wui/index.html"),
        )

        internal fun parseUserId(body: String): String? = body.safeParseJsonObject()["resourceid"]
            ?.takeIf { !it.isNull }?.stringValue?.takeIf { it.isNotBlank() && it != "0" }
    }
}
