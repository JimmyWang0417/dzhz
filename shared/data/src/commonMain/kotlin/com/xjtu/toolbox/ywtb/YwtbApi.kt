package com.xjtu.toolbox.ywtb

import com.xjtu.toolbox.auth.CasRequest
import com.xjtu.toolbox.auth.SiteChannel
import com.xjtu.toolbox.auth.SiteRules
import com.xjtu.toolbox.auth.YwtbToken
import com.xjtu.toolbox.auth.read
import com.xjtu.toolbox.auth.requireSuccess

/** 一网通办的只读接口。身份令牌由会话附上，失效时自动重登再读。 */
class YwtbApi(private val site: SiteChannel) {
    /** 本人资料。 */
    suspend fun getUserInfo(): UserInfo =
        site.read(CasRequest(YwtbProfile.URL, YwtbProfile.headers)).let { YwtbProfile.parse(it.code, it.text) }

    /** 用 POST 查询，返回原文。[headers] 的参数是令牌里的学号，要写进请求头。 */
    suspend fun query(url: String, body: String, headers: (subject: String?) -> Map<String, String>): String {
        if (site.token(SiteRules.YWTB_TOKEN) == null) site.ensureLogin()
        val subject = site.token(SiteRules.YWTB_TOKEN)?.let(YwtbToken::subject)
        return site.read(CasRequest(url, headers(subject), json = body)).requireSuccess().text
    }
}
