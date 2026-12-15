package com.xjtu.toolbox.desktop

import com.xjtu.toolbox.FakeCampusProxy
import com.xjtu.toolbox.account.AccountContext
import com.xjtu.toolbox.desktop.jiaocai1.DesktopJiaocai1ShelfStore
import com.xjtu.toolbox.library.LibraryFakeUpstream
import com.xjtu.toolbox.library.TestRsaKey
import com.xjtu.toolbox.network.PersistentCookieJar
import com.xjtu.toolbox.platform.JvmCredentialStore
import com.xjtu.toolbox.platform.dataRootOverride
import com.xjtu.toolbox.platform.wipeSecureStore
import java.nio.file.Files
import kotlinx.coroutines.runBlocking

/**
 * 桌面端「站点登录装配」测试共用的夹具：起假上游、清掉上一个测试留下的 cookie / 快照 / 凭据 / 书架，
 * 在临时数据根里跑 [block]。[tag] 只用来给临时目录起名。
 */
internal fun withDesktopFakeCampus(tag: String, block: (fake: FakeCampusProxy) -> Unit) {
    val fake = FakeCampusProxy(casEnabled = true)

    dataRootOverride = Files.createTempDirectory("xjtu-desktop-$tag-test").toFile()
    val suffix = AccountContext.suffixFor(LibraryFakeUpstream.USERNAME)
    for (base in listOf("cookies_normal", "cookies_webvpn", "sites_normal", "sites_webvpn")) {
        wipeSecureStore("${base}_default")
        wipeSecureStore("$base$suffix")
    }
    wipeSecureStore(JvmCredentialStore.FILE_NAME)
    wipeSecureStore(accountScopedStoreName(DesktopJiaocai1ShelfStore.STORE_NAME, null))
    wipeSecureStore(accountScopedStoreName(DesktopJiaocai1ShelfStore.STORE_NAME, LibraryFakeUpstream.USERNAME))
    for (name in listOf(
        "cookies_normal_default", "cookies_webvpn_default",
        "cookies_normal$suffix", "cookies_webvpn$suffix",
    )) {
        PersistentCookieJar(name).clear()
    }
    AccountContext.activeAccountId = null

    FakeCampusProxy.installFakeUpstreams()
    fake.start()
    try {
        block(fake)
    } finally {
        fake.close()
        dataRootOverride = null
    }
}

/** 预置了假上游 RSA 公钥的 [DesktopAuth]（没有它登录会去取那个不在夹具里的公钥路径）。 */
internal fun newDesktopAuth(): DesktopAuth {
    val store = JvmCredentialStore()
    store.rsaPublicKey = TestRsaKey.publicKeyBase64
    return DesktopAuth(store)
}

/** 用假上游的账号密码登录并等预热结束。 */
internal fun loginDesktop(auth: DesktopAuth): Boolean {
    auth.username = LibraryFakeUpstream.USERNAME
    auth.password = LibraryFakeUpstream.PASSWORD
    return runBlocking { auth.login().also { auth.awaitPrewarm() } }
}
