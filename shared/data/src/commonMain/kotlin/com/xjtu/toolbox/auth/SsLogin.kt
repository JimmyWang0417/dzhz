package com.xjtu.toolbox.auth

import kotlinx.io.IOException

internal class SsLogin(client: CasClient, visitorId: String?, cachedRsaKey: String?) :
    XJTULogin(LOGIN_URL, client, visitorId, cachedRsaKey) {
    override fun postLogin(response: CasResponse) {
        val appId = client.casCall(CasRequest(APP_INDEX)).casUse { resp ->
            val body = resp.casText()
            if (XJTULogin.isSafetyVerifyPage(body)) throw SafetyVerifyRequiredException(resp, body)
            if (!casAtSite(resp.casUrl.toString(), HOST)) throw IOException("智慧社区登录没有完成，请重新登录")
            APP_ID_IN_PAGE.find(body)?.groupValues?.get(1) ?: DEFAULT_APP_ID
        }
        // 页面脚本（spriteFrame.js）启动时的两步：先取角色配置，再取菜单——后者把默认角色写进会话
        val app = """{"APPID":"$appId","APPNAME":"$APP_NAME"}"""
        post(client, "$PUB_BASE/MobileCommon/getSelRoleConfig.do", app)
        if (!post(client, "$PUB_BASE/MobileCommon/getMenuInfo.do", app)) {
            throw IOException("智慧社区没有分配到身份，请稍后重试")
        }
    }

    companion object {
        const val HOST = "ss.xjtu.edu.cn"
        const val APP_NAME = "swmsyxsfzapp"
        const val APP_BASE = "https://ss.xjtu.edu.cn/xsfw/sys/$APP_NAME"
        const val APP_INDEX = "$APP_BASE/*default/index.do"
        private const val PUB_BASE = "https://ss.xjtu.edu.cn/xsfw/sys/swpubapp"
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
            post(client, "$APP_BASE/myInfoController/getWdbmInfo.do", """{"PAGENUM":1,"PAGESIZE":1,"querySetting":"[]"}""")

        private fun post(client: CasClient, url: String, data: String): Boolean {
            val headers = mapOf("X-Requested-With" to "XMLHttpRequest", "Referer" to APP_INDEX)
            return client.casCall(CasRequest(url, headers, listOf("data" to data))).casUse { resp ->
                resp.code == 200 && casAtSite(resp.casUrl.toString(), HOST) && OK_CODE.containsMatchIn(resp.casText())
            }
        }
    }
}
