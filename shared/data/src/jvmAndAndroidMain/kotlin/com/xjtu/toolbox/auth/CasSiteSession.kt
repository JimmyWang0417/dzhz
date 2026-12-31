package com.xjtu.toolbox.auth

import okhttp3.OkHttpClient

/**
 * 通过 [XJTULogin] 状态机完成 CAS 认证的站点会话基类。
 *
 * 大多数业务子系统的登录形态相同——访问站点 loginUrl，被重定向到 login.xjtu.edu.cn，
 * 走 CAS 验证后回调到本站 service URL 完成 SSO 并写入本站 cookies。差异点：
 * - loginUrl 不同 → [createLogin] 提供。
 * - 本科/研究生身份选择 → [accountType] 覆盖。
 * - 局部 token 提取（JWT / Authorization header 等）→ [onLoginSuccess] 处理。
 *
 * 子类一般 20-50 行。
 */
abstract class CasSiteSession(
    siteKey: String,
    siteName: String,
    mustUseWebVpn: Boolean = true,
) : SiteSession(siteKey, siteName, mustUseWebVpn) {

    /** 子类提供本站的 [XJTULogin] 实例工厂。OkHttpClient 已绑定 backend cookieJar，子类直接传入即可。 */
    protected abstract fun createLogin(
        client: OkHttpClient,
        visitorId: String?,
        cachedRsaKey: String?,
    ): XJTULogin

    /** 若账户存在多重身份，本站选择哪一种。默认研究生。 */
    protected open val accountType: XJTULogin.AccountType
        get() = owner.accountType

    /** 登录成功后回调。子类可在此提取本站局部 token，写入 [localToken]。 */
    protected open fun onLoginSuccess(login: XJTULogin) {
        localToken.putAll(SiteRules.tokens(login))
    }

    /** 同一条路上的 CAS 登录共用一份 TGC，要串行，前台优先，见 [LoginGate]。 */
    override suspend fun runLogin(username: String, password: String, backend: SessionBackend) =
        backend.loginGate.withLock(foreground = !silentLogin) {
            val login = createLogin(backend.client, owner.fpVisitorId, owner.cachedRsaKey)
            login.authenticateSite(
                username, password, siteKey, siteName, accountType, silentLogin, owner.manager.mfaCoordinator,
            ) { checkSessionGuard() }
            owner.adoptFromLogin(login)
            onLoginSuccess(login)
        }
}
