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
        get() = manager?.accountType ?: XJTULogin.AccountType.UNDERGRADUATE

    /** 登录成功后回调。子类可在此提取本站局部 token，写入 [localToken]。 */
    protected open fun onLoginSuccess(login: XJTULogin) {}

    /** 同一 backend 的 CAS 登录串行、前台优先，见 [LoginGate]。 */
    override suspend fun runLogin(username: String, password: String, backendHint: SessionBackend?) {
        // backendHint 是 ensureLogin 校验账号代数时捕获的那份绑定（CodeRabbit 七轮核）：
        // 切号重绑发生在校验之后时，仍用捕获的旧账号 backend，凭据与 backend 必然同源；
        // 只有调用方没带 hint（无代数校验的路径）才读当前属性。
        val backend = checkNotNull(backendHint ?: backend) { "[$siteKey] backend not bound" }
        backend.loginGate.withLock(foreground = !silentLogin) { runCasLogin(backend, username, password) }
    }

    private suspend fun runCasLogin(backend: SessionBackend, username: String, password: String) {
        checkSessionGuard()
        val xl = createLogin(
            client = backend.client,
            visitorId = manager?.fpVisitorId,
            cachedRsaKey = manager?.cachedRsaKey,
        )

        xl.authenticateSite(
            username, password, siteKey, siteName, accountType, silentLogin, manager?.mfaCoordinator,
            checkSession = { checkSessionGuard() },
        )
        manager?.adoptFromLogin(xl)
        onLoginSuccess(xl)
    }
}
