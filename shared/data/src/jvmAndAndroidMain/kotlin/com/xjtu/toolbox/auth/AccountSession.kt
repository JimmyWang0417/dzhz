// l10n-ignore-file
package com.xjtu.toolbox.auth

import com.xjtu.toolbox.webvpn.WebVpnUtil
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.Request
import java.util.concurrent.ConcurrentHashMap

/**
 * 一个账号的整份登录会话：直连、网关两条路各自的 cookie 和快照，各站点的会话，账号密码、
 * 设备指纹，以及网关自己的登录。
 *
 * 切号时由 [SessionManager] 关掉旧的、另建一份，不在原地换账号。所以会话里的代码不用再问
 * 「账号换了没有」：拿着旧会话的调用会被取消，报 [AccountSwitchedException]。落盘的 cookie 和
 * 快照留着，切回来接着用。
 */
internal class AccountSession(
    val manager: SessionManager,
    /** 所属账号的命名空间；null 是启动后还没恢复账号时的那一份。 */
    val accountSuffix: String?,
) {
    val logins: AccountLogins = AccountLogins(
        onRejectionChanged = { manager.publishPasswordRejection(this) },
        trace = manager::recordDiagnostic,
    )
    private val backends = AccessMode.entries.associateWith {
        SessionBackend.create(it, accountSuffix ?: SessionManager.ANONYMOUS_SUFFIX)
    }

    /** 登记和换路要互斥：换路时不能漏掉正在登记的站点。 */
    private val sitesLock = Any()
    private val sites = ConcurrentHashMap<String, SiteSession>()

    @Volatile var credentials: Pair<String, String>? = null
    @Volatile var accountType: XJTULogin.AccountType = XJTULogin.AccountType.UNDERGRADUATE

    /** 设备指纹 ID。首个完成登录的站点写入后，其余站点复用，免得学校当成新设备反复要短信。 */
    @Volatile var fpVisitorId: String? = null
    @Volatile var cachedRsaKey: String? = null

    val gateway: GatewayLogin = backend(AccessMode.WEBVPN).let { backend ->
        GatewayLogin(logins, backend.loginGate, WebVpnGateway(this, backend))
    }

    fun backend(mode: AccessMode): SessionBackend = backends.getValue(mode)

    fun site(siteKey: String): SiteSession? = sites[siteKey]

    fun siteKeys(): Set<String> = sites.keys.toSet()

    val activeSiteCount: Int get() = sites.values.count { it.hasLogin }

    fun register(site: SiteSession) {
        synchronized(sitesLock) {
            site.attach(this, backend(manager.accessModeFor(site)))
            sites[site.siteKey] = site
        }
    }

    /** 站点注销：关掉它的会话，两条路上的快照都删掉。 */
    fun unregister(siteKey: String): Boolean {
        val site = sites.remove(siteKey) ?: return false
        site.close()
        backends.values.forEach { it.snapshots.remove(siteKey) }
        return true
    }

    /** 校内外或连接方式变了：各站点换到该走的那条路，不受影响的站点不动。 */
    fun rebindSites() = synchronized(sitesLock) {
        sites.values.forEach { it.bind(backend(manager.accessModeFor(it))) }
    }

    fun adoptFromLogin(login: XJTULogin) {
        if (fpVisitorId == null) fpVisitorId = login.fpVisitorId
        if (cachedRsaKey == null) cachedRsaKey = login.getRsaPublicKey()
    }

    /** 接过验证账号时登好的状态，[verified] 清空。手上已有的 cookie 留着，同名的以新的为准。 */
    fun takeOver(verified: AccountSession) {
        backends.forEach { (mode, backend) ->
            val from = verified.backend(mode)
            from.cookieJar.exportRaw().takeIf { it.isNotBlank() }?.let(backend.cookieJar::importRaw)
            from.snapshots.copyTo(backend.snapshots, verified.siteKeys())
        }
        logins.liftRejection()
        verified.clearAuth()
    }

    /** 退出登录：密码、cookie、快照都清掉。 */
    fun clearAuth() {
        credentials = null
        logins.liftRejection()
        gateway.expire()
        sites.values.forEach { it.invalidateLogin() }
        backends.values.forEach { it.clearAuth() }
    }

    /** 这条路上登录过没有：直连看统一认证的 TGC，网关看网关票据。 */
    fun hasSessionHint(site: SiteSession): Boolean {
        val backend = site.backend ?: return false
        return if (backend.accessMode == AccessMode.WEBVPN) backend.hasGatewayTicket()
        else runCatching { backend.cookieJar.findCookieByName("TGC") }.getOrNull() != null
    }

    fun evictConnections() = backends.values.forEach { runCatching { it.client.connectionPool.evictAll() } }

    fun close() {
        logins.close()
        evictConnections() // 免得来回切账号时空闲连接越攒越多
    }
}

/** 经 OkHttp 登录 WebVPN 网关。业务请求仍按原始域名构造，由 `WebVpnInterceptor` 改写成网关地址。 */
private class WebVpnGateway(private val session: AccountSession, private val backend: SessionBackend) : GatewayPort {
    override fun hasTicket(): Boolean = backend.hasGatewayTicket()

    /**
     * 跟完 `/login?cas_login=true` 的整条跳转：网关会话还在就直接落回网关；网关过期但统一认证还登着，
     * 这一趟就是一次免密登录。只看第一跳不行：网关正常时也会先 302 到统一认证。
     */
    override suspend fun resume(): Boolean = withContext(Dispatchers.IO) {
        backend.client.newCall(Request.Builder().url(WebVpnUtil.WEBVPN_LOGIN_URL).get().build()).execute().use {
            !WebVpnUtil.isLoginLanding(it.request.url) && XJTULogin.casPath(it.request.url) == null
        }
    }

    override suspend fun login(foreground: Boolean) = withContext(Dispatchers.IO) {
        val (username, password) = session.credentials ?: throw java.io.IOException("还没登录校园账号")
        val login = XJTULogin(
            WebVpnUtil.WEBVPN_LOGIN_URL,
            existingClient = backend.client,
            visitorId = session.fpVisitorId,
            cachedRsaKey = session.cachedRsaKey,
            cookieJar = backend.cookieJar,
        )
        try {
            login.authenticateSite(
                username, password, GatewayLogin.KEY, GatewayLogin.NAME, session.accountType,
                silentLogin = !foreground, session.manager.mfaCoordinator, mfaName = GatewayLogin.MFA_NAME,
            ) { checkSessionGuard() }
        } catch (e: LoginFailedException) {
            // 落在网关代理的某个地址上，说明网关已经认了我们，报错的是它记住的那个业务站
            if (WebVpnUtil.getOriginalUrl(login.finalUrl) == null) throw e
        }
        session.adoptFromLogin(login)
    }
}
