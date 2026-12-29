package com.xjtu.toolbox.auth

import com.xjtu.toolbox.shared.data.l10n.SharedDataStrings
import com.xjtu.toolbox.util.safeString
import kotlinx.io.IOException
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject

internal class SsLogin(client: CasClient, visitorId: String?, cachedRsaKey: String?) :
    XJTULogin(LOGIN_URL, client, visitorId, cachedRsaKey) {
    override fun postLogin(response: CasResponse) {
        val appId = client.casCall(CasRequest(APP_INDEX)).casUse { resp ->
            val body = resp.casText()
            if (XJTULogin.isSafetyVerifyPage(body)) throw SafetyVerifyRequiredException(resp, body)
            if (!casAtSite(resp.casUrl.toString(), HOST)) throw IOException(SharedDataStrings.current.authSsLoginIncomplete)
            APP_ID_IN_PAGE.find(body)?.groupValues?.get(1) ?: DEFAULT_APP_ID
        }
        // 页面脚本（spriteFrame.js）启动时的两步：先取角色配置，再取菜单——后者把默认角色写进会话
        val app = """{"APPID":"$appId","APPNAME":"$APP_NAME"}"""
        post(client, ROLE_CONFIG, app)
        if (!post(client, MENU_INFO, app)) {
            throw IOException(SharedDataStrings.current.authSsNoRole)
        }
    }

    companion object {
        const val HOST = "ss.xjtu.edu.cn"
        const val APP_NAME = "swmsyxsfzapp"
        const val SYS = "https://$HOST/xsfw/sys"
        const val APP_BASE = "$SYS/$APP_NAME"
        const val APP_INDEX = "$APP_BASE/*default/index.do"
        const val ROLE_CONFIG = "$SYS/swpubapp/MobileCommon/getSelRoleConfig.do"
        const val MENU_INFO = "$SYS/swpubapp/MobileCommon/getMenuInfo.do"
        const val MY_APPLICATIONS = "myInfoController/getWdbmInfo.do"
        const val MY_APPLICATIONS_URL = "$APP_BASE/$MY_APPLICATIONS"
        /** 首页 `WIS_CONFIG.APPID`；页面里取不到时用这个（2026-11 实测值）。 */
        private const val DEFAULT_APP_ID = "6474976736708742"
        private val APP_ID_IN_PAGE = Regex("""APPID\s*:\s*"(\d+)"""")
        private val OK_CODE = Regex(""""code"\s*:\s*"?0"?\s*[,}]""")

        /**
         * 从应用首页进，让 ss 自己发起 OAuth（client_id=1707）。直接从 CAS authorize 进的话，
         * ss 收到不是自己发起的 code 会重走一遍授权，登完再跳回最初那个用过的 code → 404。
         */
        const val LOGIN_URL = APP_INDEX

        fun validate(client: CasClient): Boolean =
            post(client, MY_APPLICATIONS_URL, """{"PAGENUM":1,"PAGESIZE":1,"querySetting":"[]"}""")

        /** “我的报名”就是探活接口。只认当前站点返回的顶层业务成功码，不接受网页或嵌套成功码。 */
        fun validatesSession(response: CasResponse, body: String): Boolean {
            if (response.code != 200 || !casAtSite(response.casUrl.toString(), HOST) ||
                casPlainUrl(response.casUrl).toString() != MY_APPLICATIONS_URL ||
                response.casHeader("Content-Type")?.contains("text/html", ignoreCase = true) == true
            ) return false
            val root = try {
                Json.parseToJsonElement(body) as? JsonObject
            } catch (_: IllegalArgumentException) {
                null
            }
            return root?.get("code").safeString() == "0"
        }

        private fun post(client: CasClient, url: String, data: String): Boolean {
            val headers = mapOf(CasRequest.AJAX_HEADER, "Referer" to APP_INDEX)
            return client.casSingleHop(CasRequest(url, headers, listOf("data" to data))).casUse { resp ->
                if (url == ROLE_CONFIG && resp.code in 300..399) throw IOException(SharedDataStrings.current.authSsRoleRedirect)
                if (url == MY_APPLICATIONS_URL) return@casUse validatesSession(resp, resp.casText())
                resp.code == 200 && casAtSite(resp.casUrl.toString(), HOST) && OK_CODE.containsMatchIn(resp.casText())
            }
        }
    }
}
