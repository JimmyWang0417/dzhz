package com.xjtu.toolbox.auth

import com.xjtu.toolbox.account.Account
import com.xjtu.toolbox.jiaocai.JiaocaiLogin
import com.xjtu.toolbox.jiaocai1.Jiaocai1ApiCore
import com.xjtu.toolbox.jiaocai1.Jiaocai1BookHandle
import com.xjtu.toolbox.jiaocai1.Jiaocai1PageDisk
import com.xjtu.toolbox.jiaocai1.Jiaocai1PageLoaderCore
import com.xjtu.toolbox.jiaocai1.Jiaocai1Paging
import com.xjtu.toolbox.jiaocai1.TextbookImage
import com.xjtu.toolbox.jiaocai1.TextbookImages
import com.xjtu.toolbox.jiaocai1.resolveTextbookCoverRedirect
import com.xjtu.toolbox.settings.SettingsStore
import com.xjtu.toolbox.webvpn.CampusWebVpnCodec
import com.xjtu.toolbox.webvpn.WebVpnUrl
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpMethod
import io.ktor.http.HttpStatusCode
import io.ktor.http.Url
import io.ktor.http.encodedPath
import io.ktor.http.headersOf
import java.nio.file.Files
import javax.crypto.Cipher
import javax.crypto.spec.IvParameterSpec
import javax.crypto.spec.SecretKeySpec
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.test.runTest
import kotlinx.io.IOException
import kotlinx.io.files.Path
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class TextbookTransportTest {
    private val keyUrl = "https://login.xjtu.edu.cn/cas/jwt/publicKey"
    private val publicKey by lazy {
        val key = java.security.KeyPairGenerator.getInstance("RSA").apply { initialize(2048) }.generateKeyPair()
        val der = java.util.Base64.getEncoder().encodeToString(key.public.encoded)
        "-----BEGIN PUBLIC KEY-----\n$der\n-----END PUBLIC KEY-----"
    }
    private val loginUrl = "https://login.xjtu.edu.cn/cas/login?service=fake"
    private val portal = "https://portal.chaoxing.com/sso?nonce=test"
    private val callback = "${JiaocaiLogin.BASE}/entry/sso-login/cookie/sync"
    private val search = "${Jiaocai1ApiCore.BASE}/front/book/search/index"
    private val form = listOf("username" to "test-account", "password" to "synthetic-credential")

    @Test
    fun casRedirectsToTheApprovedPortalAsAGetWithoutSchoolHeadersOrCookies() = runTest {
        val origins = TextbookOrigins()
        val client = CasClient.create(isolatedOrigins = origins, engine = MockEngine { request ->
            when (request.url.toString()) {
                loginUrl -> {
                    assertEquals(HttpMethod.Post, request.method)
                    respond("", HttpStatusCode.Found,
                        headersOf(
                            HttpHeaders.Location to listOf(portal),
                            HttpHeaders.SetCookie to listOf("TGC=fake; Domain=xjtu.edu.cn; Path=/; Secure"),
                        ))
                }
                portal -> {
                    assertEquals(HttpMethod.Get, request.method)
                    assertNull(request.headers[HttpHeaders.Referrer])
                    assertNull(request.headers[HttpHeaders.Authorization])
                    assertNull(request.headers[HttpHeaders.Cookie])
                    respond("", HttpStatusCode.Found, headersOf(HttpHeaders.Location, callback))
                }
                callback -> {
                    assertEquals(HttpMethod.Get, request.method)
                    assertFalse("nonce" in request.url.parameters)
                    respond("ok")
                }
                else -> error("unexpected request")
            }
        })
        try {
            val request = CasRequest(loginUrl, mapOf("Authorization" to "test-value", "Referer" to loginUrl), form)
            assertEquals("ok", client.exchange(request).casText())
        } finally {
            client.close()
        }
    }

    @Test
    fun redirectsCannotReplayCredentialFormsOrEscapeTheTextbookSession() = runTest {
        for ((status, destination) in listOf(
            HttpStatusCode.TemporaryRedirect to portal,
            HttpStatusCode.PermanentRedirect to portal,
            HttpStatusCode.Found to "https://elsewhere.xjtu.edu.cn/",
            HttpStatusCode.Found to "https://portal.chaoxing.com.example.test/",
            HttpStatusCode.Found to "http://portal.chaoxing.com/",
        )) {
            var requests = 0
            val client = CasClient.create(isolatedOrigins = TextbookOrigins(), engine = MockEngine {
                requests++
                respond("", status, headersOf(HttpHeaders.Location, destination))
            })
            try {
                assertFailsWith<IOException> { client.exchange(CasRequest(loginUrl, form = form)) }
                assertFailsWith<IOException> { client.exchange(CasRequest(portal, form = form)) }
                assertEquals(1, requests)
            } finally {
                client.close()
            }
        }
        val ordinary = CasClient.create(engine = MockEngine { error("An ordinary account client cannot visit the portal") })
        try {
            assertFailsWith<CasOriginRejected> { ordinary.exchange(CasRequest(portal)) }
        } finally {
            ordinary.close()
        }
    }

    @Test
    fun vpnKeepsTheLegacyReaderOnHttpsAndComparesRedirectOriginsBeforeReplaying() = runTest {
        val codec = vpnCodec()
        val origins = TextbookOrigins(codec)
        val legacy = "${Jiaocai1ApiCore.LEGACY_BASE}/guajie/common?ssno=42"
        val wrapped = assertNotNull(origins.wire(Url(legacy)))
        assertEquals(WebVpnUrl.INSTITUTION, wrapped.host)
        assertTrue(wrapped.isHttps)
        assertEquals(legacy, origins.logical(wrapped).toString())
        assertNull(TextbookOrigins().wire(Url(legacy)))
        assertNull(origins.wire(Url(legacy.replace("guajie/common", "wrong"))))
        assertNull(origins.wire(Url(codec.toVpnUrl("https://outside.test/"))))
        assertNull(origins.wire(Url("https://${Jiaocai1ApiCore.HOST}/front/%2e%2e/search")))

        var requests = 0
        val client = CasClient.create(isolatedOrigins = origins, engine = MockEngine { request ->
            requests++
            assertEquals(codec.toVpnUrl(loginUrl), request.url.toString())
            assertEquals(codec.toVpnUrl(loginUrl), request.headers[HttpHeaders.Referrer])
            respond("", HttpStatusCode.TemporaryRedirect, headersOf(HttpHeaders.Location, codec.toVpnUrl(portal)))
        })
        try {
            assertFailsWith<IOException> {
                client.exchange(CasRequest(loginUrl, headers = mapOf("Referer" to loginUrl), form = form))
            }
            assertEquals(1, requests)
        } finally {
            client.close()
        }
    }

    @Test
    fun forcedModesSkipTheProbeAndAutomaticModeUsesTheServerVerdict() = runTest {
        data class Case(val mode: String, val verdict: String?, val viaVpn: Boolean)
        val cases = listOf(
            Case(SettingsStore.NETWORK_DIRECT, null, false),
            Case(SettingsStore.NETWORK_VPN, null, true),
            Case(SettingsStore.NETWORK_AUTO, """{"code":0,"data":true}""", false),
            Case(SettingsStore.NETWORK_AUTO, """{"code":0,"data":false}""", true),
            Case(SettingsStore.NETWORK_AUTO, """{"code":-1}""", false),
        )
        val codec = vpnCodec()
        for ((mode, verdict, viaVpn) in cases) {
            var probes = 0
            var entries = 0
            val owner = CampusSession(
                Account("fixture", "synthetic"), MfaCoordinator(),
                CasClient.create(engine = MockEngine { request ->
                    assertEquals(CampusNetworkCheck.URL, request.url.toString())
                    assertNull(request.headers["x-id-token"])
                    probes++
                    respond(checkNotNull(verdict))
                }),
                textbookClientFactory = { useVpn ->
                    assertEquals(viaVpn, useVpn)
                    val origins = TextbookOrigins(codec.takeIf { useVpn })
                    CasClient.create(isolatedOrigins = origins, engine = MockEngine { request ->
                        assertTrue(request.url.isHttps)
                        val logical = origins.logical(request.url).toString()
                        when (logical) {
                            WebVpnUrl.LOGIN_URL -> respond("", HttpStatusCode.Found,
                                headersOf(HttpHeaders.Location, codec.toVpnUrl(JiaocaiLogin.ENTRY)))
                            keyUrl -> respond(publicKey)
                            JiaocaiLogin.ENTRY -> { entries++; respond("Synthetic landing") }
                            else -> error("Unexpected fixture request")
                        }
                    })
                },
                networkMode = { mode },
            )
            try {
                if (mode == SettingsStore.NETWORK_DIRECT) {
                    assertFailsWith<IOException> {
                        owner.textbookRequest(CasRequest("${Jiaocai1ApiCore.LEGACY_BASE}/guajie/common?ssno=42"))
                    }
                    assertEquals(0, entries)
                }
                repeat(2) { owner.loginSite(LoginType.JIAOCAI, interactive = false) }
                assertTrue(owner.isSiteReady(LoginType.JIAOCAI))
                assertEquals(if (mode == SettingsStore.NETWORK_AUTO) 1 else 0, probes)
                assertEquals(if (mode == SettingsStore.NETWORK_VPN || viaVpn || verdict == """{"code":-1}""") 2 else 1, entries)
            } finally {
                owner.close()
            }
        }
    }

    @Test
    fun textbookSessionReauthenticatesAReadOnceAndDoesNotUseTheOrdinaryCookieJar() = runTest {
        var logins = 0
        var searches = 0
        val ordinary = CasClient.create(engine = MockEngine { error("Ordinary transport must stay separate") })
        val owner = CampusSession(
            Account(accountId = "test-only", password = "test-only"), MfaCoordinator(), ordinary,
            textbookClientFactory = { viaVpn ->
                assertFalse(viaVpn)
                CasClient.create(isolatedOrigins = TextbookOrigins(), engine = MockEngine { request ->
                    when (request.url.toString()) {
                        keyUrl -> respond(publicKey)
                        JiaocaiLogin.ENTRY -> {
                            logins++
                            respond("", HttpStatusCode.Found, headersOf(HttpHeaders.Location, portal))
                        }
                        portal -> respond("", HttpStatusCode.Found, headersOf(HttpHeaders.Location, callback))
                        callback -> respond("Signed in")
                        search -> {
                            assertEquals(HttpMethod.Post, request.method)
                            if (++searches == 1) respond("", HttpStatusCode.Unauthorized) else respond("Results")
                        }
                        else -> error("Unexpected request")
                    }
                })
            },
            networkMode = { SettingsStore.NETWORK_DIRECT },
        )
        try {
            assertFailsWith<IllegalArgumentException> { owner.textbookRequest(CasRequest(loginUrl, form = form)) }
            assertEquals(0, logins)
            assertEquals("Results", owner.textbookRequest(CasRequest(search, form = listOf("sw" to "C++"))).casText())
            assertEquals(2, searches)
            assertEquals(2, logins)
            assertTrue(owner.isSiteReady(LoginType.JIAOCAI))
        } finally {
            owner.close()
        }
    }

    @Test
    fun cancellingTheAccountCancelsATextbookRequestAlreadyInFlight() = runTest {
        val entered = CompletableDeferred<Unit>()
        val owner = CampusSession(
            Account(accountId = "test-only", password = "test-only"), MfaCoordinator(),
            CasClient.create(engine = MockEngine { error("Ordinary transport must stay separate") }),
            textbookClientFactory = {
                CasClient.create(isolatedOrigins = TextbookOrigins(), engine = MockEngine { request ->
                    when (request.url.toString()) {
                        keyUrl -> respond(publicKey)
                        JiaocaiLogin.ENTRY -> respond("Signed in")
                        search -> {
                            entered.complete(Unit)
                            awaitCancellation()
                        }
                        else -> error("Unexpected request")
                    }
                })
            },
            networkMode = { SettingsStore.NETWORK_DIRECT },
        )
        try {
            val call = async { owner.textbookRequest(CasRequest(search, form = emptyList())) }
            entered.await()
            owner.close()
            assertFailsWith<kotlinx.coroutines.CancellationException> { call.await() }
        } finally {
            owner.close()
        }
    }

    @Test
    fun removingAnAccountClearsOnlyItsOnlineBooksAndPropagatesCancellation() = runTest {
        val home = Files.createTempDirectory("textbook-partitions").toFile()
        try {
            fun disk(id: String) = Jiaocai1PageDisk({ Path(home.absolutePath, id) }) { 0 }
            val first = disk("a")
            val second = disk("b")
            first.write("42", "cover", byteArrayOf(1), true)
            second.write("42", "cover", byteArrayOf(2), true)
            assertEquals("cover", first.firstPageName("42"))
            first.clearPartition()
            first.clearPartition()
            assertFalse(home.resolve("a").exists())
            assertContentEquals(byteArrayOf(2), second.read("42", "cover"))
            val cancelled = Jiaocai1PageDisk({ throw kotlinx.coroutines.CancellationException() }) { 0 }
            assertFailsWith<kotlinx.coroutines.CancellationException> { cancelled.read("42", "cover") }
        } finally {
            home.deleteRecursively()
        }
    }

    private fun readerRanges(body: IntRange = IntRange.EMPTY) = List(Jiaocai1Paging.TYPE_COUNT) { type ->
        when (type) {
            0 -> 1..1 // Cover
            Jiaocai1Paging.TYPE_CONTENT -> body
            else -> IntRange.EMPTY
        }
    }

    @Test
    fun readerSharesItsPrimeRequestAndPersistsTheFirstPageWithoutStoringTheSignedUrl() = runTest {
        val home = Files.createTempDirectory("textbook-pages-test").toFile()
        val root = Path(home.absolutePath, "jiaocai1")
        val seen = mutableListOf<String>()
        val bytes = byteArrayOf(0xff.toByte(), 0xd8.toByte(), 1, 2, 3, 4, 5, 6)
        val pages = Jiaocai1PageLoaderCore(
            TextbookImages { url, headers, cover ->
                assertFalse(cover)
                assertEquals("${Jiaocai1ApiCore.BASE}/jpath/reader/reader.shtml", headers["Referer"])
                seen += url
                TextbookImage(200, url, bytes)
            },
            Jiaocai1PageDisk({ root }) { 0 },
        ) { null }
        try {
            val book = Jiaocai1BookHandle("42", "Test", "test-signed-path/", readerRanges(1..2), 2)
            assertContentEquals(bytes, pages.pageBytes(book, book.pages.first()))
            assertContentEquals(bytes, pages.cachedFirstPageBytes(book.ssno))
            assertContentEquals(bytes, pages.pageBytes(book, book.pages.first()))
            assertEquals(2, seen.size)
            assertTrue(seen.first().endsWith("?pi=2&zoom=0"))
            assertEquals(setOf("cov001.img", "first-page"), home.resolve("jiaocai1/42").list()!!.toSet())
            pages.evictBook(book.ssno)
            assertNull(pages.cachedFirstPageBytes(book.ssno))
        } finally {
            pages.closePages()
            home.deleteRecursively()
        }
    }

    @Test
    fun corruptCachedPageIsReplacedAndFreshOpenPrimesTheSameReaderPathAgain() = runTest {
        val home = Files.createTempDirectory("reader-refresh").toFile()
        val disk = Jiaocai1PageDisk({ Path(home.absolutePath) }) { 0 }
        val book = Jiaocai1BookHandle("42", "Test", "signed/", readerRanges(), 0)
        val page = book.pages.first()
        val image = byteArrayOf(0xff.toByte(), 0xd8.toByte(), 1, 2, 3, 4, 5, 6)
        val calls = java.util.concurrent.CopyOnWriteArrayList<String>()
        val pages = Jiaocai1PageLoaderCore(TextbookImages { url, _, _ ->
            calls.add(if (url.endsWith("?pi=2&zoom=0")) "prime" else "page")
            TextbookImage(200, url, image)
        }, disk) { null }
        try {
            disk.write(book.ssno, page.fileName, "bad data".encodeToByteArray(), first = true)
            assertNull(pages.cachedFirstPageBytes(book.ssno))
            val requests = List(3) { async { pages.pageBytes(book, page) } }
            requests.forEach { assertContentEquals(image, it.await()) }
            assertContentEquals(image, pages.cachedFirstPageBytes(book.ssno))
            assertEquals(listOf("prime", "page"), calls.toList())
            pages.evictBook(book.ssno)
            assertContentEquals(image, pages.pageBytes(book, page))
            assertEquals(listOf("prime", "page", "prime", "page"), calls.toList())
        } finally {
            pages.closePages()
            home.deleteRecursively()
        }
    }

    @Test
    fun evictCancelsAnInFlightPrefetchBeforeReopening() = runTest {
        val home = Files.createTempDirectory("reader-prefetch").toFile()
        val book = Jiaocai1BookHandle("42", "Test", "signed/", readerRanges(), 0)
        val started = CompletableDeferred<Unit>()
        val cancelled = CompletableDeferred<Unit>()
        val pages = Jiaocai1PageLoaderCore(TextbookImages { url, _, _ ->
            if (url.endsWith("?pi=2&zoom=0")) TextbookImage(200, url, null)
            else {
                started.complete(Unit)
                try { awaitCancellation() } finally { cancelled.complete(Unit) }
            }
        }, Jiaocai1PageDisk({ Path(home.absolutePath) }) { 0 }) { null }
        try {
            pages.prefetchWindow(book, 0)
            started.await()
            pages.evictBook(book.ssno)
            cancelled.await()
            assertNull(pages.cachedFirstPageBytes(book.ssno))
        } finally {
            pages.closePages()
            home.deleteRecursively()
        }
    }

    @Test
    fun coverRedirectsCannotLeaveTheReaderOriginEvenWithAGatewayUrl() {
        val codec = vpnCodec()
        val original = "${Jiaocai1ApiCore.BASE}/cover/a.jpg?token=test"
        val gateway = codec.toVpnUrl(original)
        val next = codec.toVpnUrl("${Jiaocai1ApiCore.BASE}/cover/b.jpg")
        val relative = Url(next).encodedPath
        assertEquals(next, resolveTextbookCoverRedirect(gateway, relative, codec::fromVpnUrl))
        assertEquals("${Jiaocai1ApiCore.BASE}/cover/b.jpg", resolveTextbookCoverRedirect(original, "b.jpg") { null })
        assertNull(resolveTextbookCoverRedirect(gateway, codec.toVpnUrl(portal), codec::fromVpnUrl))
        assertNull(resolveTextbookCoverRedirect(original, "https://outside.test/#@${Jiaocai1ApiCore.HOST}") { null })
    }

    private fun vpnCodec() = CampusWebVpnCodec { key, bytes, decrypt ->
        Cipher.getInstance("AES/CFB/NoPadding").apply {
            init(if (decrypt) Cipher.DECRYPT_MODE else Cipher.ENCRYPT_MODE,
                SecretKeySpec(key, "AES"), IvParameterSpec(key))
        }.doFinal(bytes)
    }
}
