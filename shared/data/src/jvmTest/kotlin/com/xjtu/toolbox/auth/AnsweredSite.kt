package com.xjtu.toolbox.auth

import com.xjtu.toolbox.FakeCampusProxy
import com.xjtu.toolbox.network.PersistentCookieJar
import com.xjtu.toolbox.platform.secureKeyValueStore
import okhttp3.Interceptor
import java.util.UUID

/** 把站点登记进 [manager] 的当前账号，它的请求都由 [interceptor] 应答，不联网。 */
internal fun <T : SiteSession> T.answeredBy(manager: SessionManager = newTestManager(), interceptor: Interceptor): T {
    if (this.manager !== manager) manager.register(this)
    val namespace = "answered-${UUID.randomUUID()}"
    bind(
        SessionBackend(
            AccessMode.NORMAL, PersistentCookieJar(namespace), SiteSnapshots(secureKeyValueStore(namespace)),
            webVpnInterceptor = interceptor,
        ),
    )
    return this
}

/** 进程级的网络客户端会在建会话时建出来，先装好假上游。 */
internal fun newTestManager(): SessionManager {
    FakeCampusProxy.installFakeUpstreams()
    return SessionManager()
}
