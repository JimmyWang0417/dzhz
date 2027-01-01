package com.xjtu.toolbox.lms

import com.xjtu.toolbox.auth.CasRequest
import com.xjtu.toolbox.auth.SiteCall
import com.xjtu.toolbox.auth.SiteChannel
import com.xjtu.toolbox.auth.SiteReply
import com.xjtu.toolbox.auth.read
import com.xjtu.toolbox.util.safeIntOrNull

/** 前台页面和后台摘要都用 LmsApi。网页可能变更登录身份，故在二者共用的请求入口核对。 */
internal class KtorLmsChannel(
    private val site: SiteChannel,
    private val identity: KtorLmsIdentity,
) : SiteChannel by site {
    private val profile = "${LmsLogin.BASE_URL}/${LmsIndexProfile.PROFILE}"

    private fun profileId(reply: SiteReply): Int? {
        if (!reply.isSuccessful) return null
        return parseLmsResponse(reply.text, expired = { throw KtorLmsExpired() }) { throw KtorLmsExpired() }
            .get("id").safeIntOrNull()
    }

    private suspend fun verify() = identity.verify {
        profileId(site.read(CasRequest(profile, LmsLogin.API_HEADERS)))
    }

    override suspend fun send(request: CasRequest, call: SiteCall, method: String?, followRedirects: Boolean): SiteReply {
        val version = verify()
        val reply = site.send(request, call, method, followRedirects)
        identity.checkVersion(version)
        when (request.url) {
            profile -> identity.checkProfile(version, profileId(reply))
            "${LmsLogin.BASE_URL}/${LmsIndexProfile.PATH}" -> {
                // 新版首页可能只有组织信息。此时 LmsApi 另取 profile，也经过上面的校验。
                LmsIndexProfile.parse(reply.text).id.takeIf { it > 0 }?.let { identity.checkProfile(version, it) }
            }
        }
        return reply
    }

    override suspend fun image(url: String, referer: String?): ByteArray? {
        val version = verify()
        return site.image(url, referer).also { identity.checkVersion(version) }
    }
}
