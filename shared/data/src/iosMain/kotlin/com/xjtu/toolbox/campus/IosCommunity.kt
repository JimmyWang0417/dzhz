package com.xjtu.toolbox.campus

import com.xjtu.toolbox.community.CommunityRepo
import com.xjtu.toolbox.community.GithubAuthClient
import com.xjtu.toolbox.community.GithubDeviceAuthRepository
import com.xjtu.toolbox.community.GithubOAuthDeviceAuthRepository
import com.xjtu.toolbox.community.GithubSession
import com.xjtu.toolbox.community.SecureGithubSession
import com.xjtu.toolbox.community.communityClient
import com.xjtu.toolbox.qrlogin.CasQrLogin
import io.ktor.client.request.prepareGet
import io.ktor.client.statement.HttpResponse
import io.ktor.client.statement.bodyAsChannel
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.URLBuilder
import io.ktor.http.URLProtocol
import io.ktor.http.Url
import io.ktor.http.contentType
import io.ktor.http.takeFrom
import io.ktor.utils.io.readRemaining
import kotlinx.io.readByteArray

/** 社区要的连接。请求都不带学校的 Cookie。 */
object IosCommunity {
    private const val IMAGE_LIMIT = 8L * 1024 * 1024
    private const val MAX_REDIRECTS = 3

    // 正常由 IosAccounts 先放好；社区页先于账号打开时在这里补上
    private fun client(): GithubAuthClient =
        communityClient ?: GithubAuthClient(IosPublicHttp.client.engine).also { communityClient = it }

    /** GitHub 登录态，全 App 同一份；钥匙串暂时读不到时是 null。 */
    fun session(): GithubSession? {
        client()
        return SecureGithubSession.available()
    }

    /** 设备码登录。 */
    fun deviceAuth(): GithubDeviceAuthRepository = GithubOAuthDeviceAuthRepository(client(), CommunityRepo.CLIENT_ID)

    /**
     * 帖子里的图片和头像，匿名下载，不带 GitHub 令牌。GitHub 的附件会跳到签名地址，所以要跟跳转，
     * 每一跳都只收 HTTPS。不是图片、太大、跳转太多都返回 null。
     */
    suspend fun image(url: String): ByteArray? {
        var target = httpsUrl(url) ?: return null
        repeat(MAX_REDIRECTS + 1) {
            var next: Url? = null
            val bytes = IosPublicHttp.client.prepareGet(target).execute { response ->
                if (response.status.value in 300..399) {
                    next = response.headers[HttpHeaders.Location]
                        ?.let { location -> runCatching { URLBuilder(target).takeFrom(location).buildString() }.getOrNull() }
                        ?.let(::httpsUrl)
                    null
                } else {
                    response.imageBytes()
                }
            }
            target = next ?: return bytes
        }
        return null
    }

    private fun httpsUrl(raw: String): Url? =
        runCatching { Url(raw) }.getOrNull()?.takeIf { it.protocol == URLProtocol.HTTPS && it.user == null && it.password == null }

    private suspend fun HttpResponse.imageBytes(): ByteArray? {
        // 有的图床不写图片类型，只报二进制
        val type = contentType()
        if (status != HttpStatusCode.OK || type?.contentType != "image" && type?.contentSubtype != "octet-stream") return null
        return bodyAsChannel().readRemaining(IMAGE_LIMIT + 1).readByteArray().takeIf { it.isNotEmpty() && it.size <= IMAGE_LIMIT }
    }
}

/**
 * 用当前账号的统一身份认证去授权电脑端登录。每一步都是用户扫码、点确认触发的，失败不重发；
 * 账号换了会抛异常。
 */
fun IosCampusSession.casQrTransport(): CasQrLogin.Transport = accounts.qrTransport(epoch, accountId)
