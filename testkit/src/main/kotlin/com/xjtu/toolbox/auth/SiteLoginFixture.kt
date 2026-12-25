package com.xjtu.toolbox.auth

import com.xjtu.toolbox.FakeCampusProxy
import com.xjtu.toolbox.FakeUpstreamProxySelector
import com.xjtu.toolbox.account.AccountContext
import com.xjtu.toolbox.library.LibraryFakeUpstream
import com.xjtu.toolbox.library.TestRsaKey
import com.xjtu.toolbox.network.HttpClients
import com.xjtu.toolbox.network.PersistentCookieJar
import com.xjtu.toolbox.platform.dataRootOverride
import com.xjtu.toolbox.platform.wipeSecureStore
import java.nio.file.Files
import kotlinx.coroutines.runBlocking

/**
 * 钉住测试共用的「真登录」骨架（单站点）：起假上游、清掉上一个测试留下的 cookie 与站点快照、
 * 注册 [session]、用假上游的账号走一遍真登录，然后把登录好的站点交给 [block]。
 *
 * 各站点之间只差站点类，存储键与临时目录名都由 [SiteSession.siteKey] 推出来。
 * 要同时登录多个站点、或者要拿 [SessionManager] 本身，用 [withSiteLogins]。
 *
 * @param configure 登录前对 [SessionManager] 的额外配置（例如挂 `onYwtbToken`）。
 */
fun withSiteLogin(
    session: SiteSession,
    configure: SessionManager.() -> Unit = {},
    block: (site: SiteSession, fake: FakeCampusProxy) -> Unit,
) = withSiteLogins(session, configure = configure) { _, sites, fake -> block(sites.single(), fake) }

/** 多站点版：[sessions] 依次注册、依次登录；[block] 拿到的 `sites` 与 [sessions] 同序。 */
fun withSiteLogins(
    vararg sessions: SiteSession,
    configure: SessionManager.() -> Unit = {},
    block: (manager: SessionManager, sites: List<SiteSession>, fake: FakeCampusProxy) -> Unit,
) {
    require(sessions.isNotEmpty()) { "至少要登录一个站点" }
    FakeCampusProxy.installFakeUpstreams()
    // 客户端只在建出来那一刻认代理：先跑的测试没装假上游就建了它，这里再装也晚了，登录会打到真的学校站点
    check(HttpClients.base.proxySelector === FakeUpstreamProxySelector) {
        "HttpClients 在装假上游之前就建好了：给同一进程里先跑的、会碰网络客户端的测试类补上 FakeCampusProxy.installFakeUpstreams()"
    }
    val fake = FakeCampusProxy(casEnabled = true)

    dataRootOverride = Files.createTempDirectory("xjtu-${sessions.first().siteKey}-login-test").toFile()
    val suffix = AccountContext.suffixFor(LibraryFakeUpstream.USERNAME)
    for (base in listOf("cookies_normal", "cookies_webvpn", "sites_normal", "sites_webvpn")) {
        wipeSecureStore("${base}_default")
        wipeSecureStore("$base$suffix")
    }
    for (name in listOf(
        "cookies_normal_default", "cookies_webvpn_default",
        "cookies_normal$suffix", "cookies_webvpn$suffix",
    )) {
        PersistentCookieJar(name).clear()
    }
    AccountContext.activeAccountId = null

    fake.start()
    try {
        val manager = SessionManager().apply {
            // 照真机路径预置「缓存过的 RSA 公钥」：没有它 `XJTULogin` 会去
            // `https://login.xjtu.edu.cn/cas/jwt/publicKey` 取，而那个路径不在夹具里。
            cachedRsaKey = TestRsaKey.publicKeyBase64
            for (session in sessions) register(session)
            setCredentials(LibraryFakeUpstream.USERNAME, LibraryFakeUpstream.PASSWORD)
            configure()
        }
        val sites = sessions.map { session ->
            val site = runBlocking { manager.ensureSite(session.siteKey, userInitiated = true) }
            check(site.hasLogin) { "假上游上的真登录应当成功：${session.siteKey}" }
            site
        }
        block(manager, sites, fake)
    } finally {
        fake.close()
        dataRootOverride = null
        AccountContext.activeAccountId = null
    }
}
