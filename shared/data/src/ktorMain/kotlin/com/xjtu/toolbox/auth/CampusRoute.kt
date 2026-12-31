// l10n-ignore-file
package com.xjtu.toolbox.auth

import com.xjtu.toolbox.webvpn.WebVpnUrl
import kotlinx.io.IOException
import kotlin.concurrent.Volatile

/**
 * 到站点的一条路：一个客户端，带着它自己的 cookie。网关背后各站点的 cookie 互相隔离，所以各有各的路，
 * 只共用网关票据。
 */
internal class CampusRoute(session: CampusSession, val client: CasClient) {
    /** 这个客户端上的统一认证登录共用一份 TGC，要一个一个来，前台优先。不同的路互不等待。 */
    val gate = LoginGate()
    val gateway = GatewayLogin(session.logins, gate, CampusGateway(session, client), session.gatewayGate)
    val viaVpn: Boolean get() = client.isolatedOrigins?.throughVpn == true
}

private class CampusGateway(private val session: CampusSession, private val client: CasClient) : GatewayPort {
    override fun hasTicket(): Boolean =
        !client.casCookieValue("${WebVpnUrl.GATEWAY_ORIGIN}/", checkNotNull(officialLoginCookie(WebVpnUrl.INSTITUTION))).isNullOrEmpty()

    override suspend fun resume(): Boolean = try {
        !needsLogin(client.exchange(CasRequest(WebVpnUrl.LOGIN_URL)).casUrl)
    } catch (e: CasOriginRejected) {
        // 网关已登录时会跳回它记住的上次访问地址。那可能是另一个站点，这条路不许去，但说明网关认了我们
        if (!e.toProxiedSite) throw e
        true
    }

    override suspend fun login(foreground: Boolean) {
        val login = object : XJTULogin(
            WebVpnUrl.LOGIN_URL, client, session.visitor, session.key, requireHttpsCredentials = true,
        ) {
            override fun postLogin(response: CasResponse) {
                if (needsLogin(response.casUrl)) throw AuthExpiredException(GatewayLogin.NAME)
            }
        }
        session.submit(login, GatewayLogin.KEY, GatewayLogin.NAME, silent = !foreground, mfaName = GatewayLogin.MFA_NAME)
    }

    private fun needsLogin(url: CasUrl): Boolean = WebVpnUrl.isLoginLanding(url) || XJTULogin.casPath(url) != null
}

/**
 * 会话里的一个站点。登录状态的规则各端共用，见 [SiteLoginState]；登好的 [XJTULogin] 就是凭证，令牌在它身上。
 *
 * @param route 现在该走哪条路，走网关的先把网关登好。
 * @param create 在这条路上建一次登录，还不联网。
 * @param probe 令牌还在不在有效期内；没有办法知道的返回 null，靠业务请求发现失效。
 */
internal class CampusSite(
    private val session: CampusSession,
    private val key: String,
    private val label: String,
    private val route: suspend (foreground: Boolean) -> CampusRoute,
    private val create: (CasClient) -> XJTULogin,
    private val probe: (XJTULogin) -> Boolean? = { null },
) : SiteLoginPort<CampusRoute> {
    private val state = SiteLoginState(key, label, session.logins, this, onChanged = session::publishReadySites)

    @Volatile private var credential: XJTULogin? = null

    val login: XJTULogin? get() = credential.takeIf { state.hasLogin }
    val hasLogin: Boolean get() = state.hasLogin
    val recentlyValidated: Boolean get() = state.recentlyValidated
    val loginEpoch: Long get() = state.loginEpoch
    val currentRoute: CampusRoute? get() = state.route

    suspend fun ensure(interactive: Boolean): XJTULogin {
        // 刚登好就换了路时凭证已经清掉，按新的一条再来
        while (true) {
            state.ensure(userInitiated = interactive, silent = session.isSilent(interactive))
            login?.let { return it }
        }
    }

    /** 发现 [used] 这份凭证失效了。别的请求可能刚登好新的，那份不动。 */
    fun invalidate(used: XJTULogin) {
        if (credential === used) state.route?.gateway?.expire()
        state.unbind { credential === used }
    }

    /** 失效可能是网关先过期引起的，重登前让它重新确认一次；也可能是换了网，路要重新选。 */
    fun invalidate() {
        state.route?.gateway?.expire()
        state.unbind()
    }

    fun close() = state.close()

    override suspend fun prepare(foreground: Boolean, userInitiated: Boolean): CampusRoute {
        state.route?.takeIf { state.hasLogin }?.let { return it }
        return route(foreground).also(state::bind)
    }

    override suspend fun probe(route: CampusRoute): Boolean? = credential?.let(probe)

    override suspend fun login(route: CampusRoute, silent: Boolean): () -> Unit {
        val login = create(route.client)
        try {
            route.gate.withLock(foreground = !silent) { session.submit(login, key, label, silent) }
        } catch (e: IOException) {
            session.noteUnreachable(e, route.viaVpn)
            throw e
        }
        return { credential = login }
    }

    override fun clear() {
        credential = null
    }
}
