package com.xjtu.toolbox.jiaocai

import com.xjtu.toolbox.util.redactUrl
import com.xjtu.toolbox.platform.Log
import com.xjtu.toolbox.auth.XJTULogin
import com.xjtu.toolbox.auth.CasClient
import com.xjtu.toolbox.auth.CasResponse
import com.xjtu.toolbox.auth.casResponseUrl

/**
 * 西安交通大学教材中心登录
 *
 * 认证链路：
 * jiaocai.lib.xjtu.edu.cn/entry/login
 *   → XJTU CAS (login.xjtu.edu.cn)
 *   → 超星 SSO (portal.chaoxing.com)
 *   → /entry/sso-login/cookie/sync（设置教材平台 cookie）
 *
 * 关键 cookie: UID, _d, fid, vc3, uf, p_auth_token, SESSION
 */
class JiaocaiLogin internal constructor(
    existingClient: CasClient?,
    visitorId: String?,
    cachedRsaKey: String?,
    requireHttpsCredentials: Boolean,
) : XJTULogin(
    loginUrl = ENTRY,
    existingClient = existingClient,
    visitorId = visitorId,
    cachedRsaKey = cachedRsaKey,
    requireHttpsCredentials = requireHttpsCredentials,
) {
    constructor(existingClient: CasClient? = null, visitorId: String? = null, cachedRsaKey: String? = null) :
        this(existingClient, visitorId, cachedRsaKey, requireHttpsCredentials = false)

    companion object {
        internal const val HOST = "jiaocai.lib.xjtu.edu.cn"
        internal const val BASE = "https://$HOST"
        internal const val ENTRY = "$BASE/entry/login"
        private const val TAG = "JiaocaiLogin"
    }

    /** 会话没建好时由 [JiaocaiApi] 跟 JS 跳转链补上，这里不用再探。 */
    override fun postLogin(response: CasResponse) {
        Log.d(TAG, "postLogin: finalUrl=${response.casResponseUrl().toString().redactUrl()}, bodyLen=${lastResponseBody.length}")
    }
}
