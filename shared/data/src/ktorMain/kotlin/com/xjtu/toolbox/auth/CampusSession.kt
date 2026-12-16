package com.xjtu.toolbox.auth

import com.xjtu.toolbox.account.Account
import com.xjtu.toolbox.account.AccountVerification
import com.xjtu.toolbox.account.freshRsaPublicKey
import com.xjtu.toolbox.lms.LmsLogin
import com.xjtu.toolbox.platform.secureRandomInt
import com.xjtu.toolbox.util.toHex
import io.ktor.http.*
import kotlinx.coroutines.*
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.io.IOException
import kotlin.time.Clock

/** A session has one owner, one cookie jar and a serial CAS login gate. */
internal class CampusSession(
    val account: Account,
    private val mfa: MfaCoordinator,
    private val client: CasClient,
) {
    private val lock = Mutex()
    private val sites = mutableMapOf<LoginType, XJTULogin>()
    private val visitor = account.fpVisitorId ?: ByteArray(16) { secureRandomInt(256).toByte() }.toHex()
    private var key = account.freshRsaPublicKey(Clock.System.now().toEpochMilliseconds())
    private val lifetime = Job()

    fun close() {
        lifetime.cancel()
        client.close()
    }

    suspend fun verify(includeYwtb: Boolean): AccountVerification {
        ensure(LoginType.JWXT, interactive = true, fresh = true)
        if (includeYwtb) ensure(LoginType.YWTB, interactive = true)
        return AccountVerification(fpVisitorId = visitor, rsaPublicKey = key)
    }

    private suspend fun ensure(type: LoginType, interactive: Boolean, fresh: Boolean = false) =
        withContext(Dispatchers.IO) {
            val caller = currentCoroutineContext()
            lock.withLock {
                lifetime.ensureActive()
                sites[type]?.let { return@withLock it }
                val auth = when (type) {
                    LoginType.JWXT -> JwxtLogin(client, visitor, key, allowExistingSession = !fresh)
                    LoginType.YWTB -> YwtbLogin(client, visitor, key)
                    LoginType.LMS -> LmsLogin(client, visitor, key)
                    LoginType.CAMPUS_CARD -> CampusCardLogin(client, visitor)
                    LoginType.LIBRARY -> LibraryLogin(client, visitor, key, LIBRARY_GATEWAY)
                    else -> throw IllegalArgumentException("不支持的认证类型")
                }
                auth.authenticateSite(account.accountId, account.password, type.name, type.label,
                    account.accountType.toXjtuLoginAccountType(), !interactive, mfa) {
                    caller.ensureActive()
                    lifetime.ensureActive()
                }
                key = auth.getRsaPublicKey() ?: key
                sites[type] = auth
                auth
            }
        }

    suspend fun request(url: String, body: String?, interactive: Boolean): String {
        val target = Url(url)
        val type = when {
            url.startsWith(LIBRARY_GATEWAY + "/") -> LoginType.LIBRARY
            url.startsWith(LmsLogin.BASE_URL + "/") -> LoginType.LMS
            url.startsWith(CampusCardLogin.BASE_URL + "/") -> LoginType.CAMPUS_CARD
            url.startsWith(XJTULogin.JWXT_URL.substringBefore("/jwapp/") + "/jwapp/") -> LoginType.JWXT
            else -> throw IOException("校园请求地址无效")
        }
        val site = ensure(type, interactive)
        val request = if (site is CampusCardLogin) {
            require(body == null)
            site.makeAuthRequest(url).request
        } else {
            val headers = mutableMapOf("X-Requested-With" to "XMLHttpRequest")
            if (type == LoginType.LMS) headers["Referer"] = LmsLogin.BASE_URL + "/user/courses"
            CasRequest(url, headers,
                form = body?.takeUnless { type == LoginType.LMS }?.let { raw ->
                    parseQueryString(raw).entries().flatMap { (k, values) -> values.map { k to it } }
                },
                json = body?.takeIf { type == LoginType.LMS },
            )
        }
        val response = client.exchange(request)
        lifetime.ensureActive()
        val text = response.casText()
        if (response.casUrl.host != target.host || response.code == 401 || response.code == 403 ||
            (text.trimStart().startsWith("<") && CasLoginPages.isAuthFailureResponse(text))) {
            lock.withLock { if (sites[type] === site) sites.remove(type) }
            throw AuthExpiredException(type.label)
        }
        if (response.code !in 200..299) throw IOException("服务返回 HTTP " + response.code)
        return text
    }

    companion object {
        // HTTPS gateway for the university's HTTP-only library service.
        const val LIBRARY_GATEWAY = "https://webvpn.xjtu.edu.cn/http-8086/77726476706e69737468656265737421e2f00f902e322648741c9ce29d51367bae38"
    }
}
