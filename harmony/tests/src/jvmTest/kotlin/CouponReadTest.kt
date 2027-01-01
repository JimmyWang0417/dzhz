package com.xjtu.toolbox.coupon

import com.xjtu.toolbox.account.Account
import com.xjtu.toolbox.account.AccountContext
import com.xjtu.toolbox.account.AccountStore
import com.xjtu.toolbox.account.KtorAccounts
import com.xjtu.toolbox.account.SyntheticAccountVault
import com.xjtu.toolbox.auth.AccountSwitchedException
import com.xjtu.toolbox.auth.AuthExpiredException
import com.xjtu.toolbox.auth.CampusHttpError
import com.xjtu.toolbox.auth.CampusSession
import com.xjtu.toolbox.auth.CasClient
import com.xjtu.toolbox.auth.CasRequest
import com.xjtu.toolbox.auth.CouponLogin
import com.xjtu.toolbox.auth.LoginType
import com.xjtu.toolbox.auth.MfaCoordinator
import com.xjtu.toolbox.auth.SiteCall
import com.xjtu.toolbox.auth.SiteChannel
import com.xjtu.toolbox.auth.SiteReply
import com.xjtu.toolbox.auth.channel
import com.xjtu.toolbox.home.HomeStat
import com.xjtu.toolbox.home.mobileCouponSummary
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.MockRequestHandleScope
import io.ktor.client.engine.mock.respond
import io.ktor.client.request.HttpResponseData
import io.ktor.http.ContentType
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpMethod
import io.ktor.http.HttpStatusCode
import io.ktor.http.content.OutgoingContent
import io.ktor.http.encodedPath
import io.ktor.http.headersOf
import java.security.KeyPairGenerator
import java.util.Base64
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.io.IOException
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import kotlin.test.*

class CouponReadTest {
    @Test
    fun originalLoginQueriesAndImageUseTheAccountSession() = runBlocking {
        val tokens = mutableListOf<String?>()
        var exchanges = 0
        var lists = 0
        val image = byteArrayOf(0x89.toByte(), 0x50, 0x4e, 0x47)
        val client = CasClient.create(engine = MockEngine { request ->
            fun body() = assertIs<OutgoingContent.ByteArrayContent>(request.body).bytes().decodeToString()
            when {
                request.url.toString() == CouponLogin.buildCouponOAuthUrl() -> {
                    assertEquals("1596", request.url.parameters["client_id"])
                    respond("", HttpStatusCode.Found, headersOf(HttpHeaders.Location, ORG_CALLBACK))
                }
                request.url.toString() == ORG_CALLBACK -> respond(
                    "", HttpStatusCode.Found, headersOf(HttpHeaders.Location, RECEIVE_CALLBACK),
                )
                request.url.toString() == RECEIVE_CALLBACK -> respond("synthetic callback")
                request.url.encodedPath == "/sso/login" -> {
                    assertEquals(HttpMethod.Post, request.method)
                    assertEquals("synthetic-code", request.url.parameters["code"])
                    assertEquals("fixture-type", request.url.parameters["userType"])
                    assertEquals("fixture-employee", request.url.parameters["employeeNo"])
                    assertEquals("""{"json":true}""", body())
                    if (++exchanges == 1) {
                        respond("{}", headers = headersOf(HttpHeaders.Authorization, "Bearer eyJ.fixture-one"))
                    } else {
                        respond("""{"data":{"access_token":"eyJ.fixture-two"}}""")
                    }
                }
                request.url.toString() == CouponProtocol.LIST_URL -> {
                    assertEquals(HttpMethod.Post, request.method)
                    assertEquals(CouponProtocol.headers["Referer"], request.headers["Referer"])
                    assertEquals(
                        ContentType.parse(CouponProtocol.headers.getValue(HttpHeaders.ContentType)),
                        request.body.contentType,
                    )
                    tokens += request.headers[HttpHeaders.Authorization]
                    assertEquals(
                        Json.parseToJsonElement("""{"pageNum":2,"pageSize":20,"obj":{"typeId":4,"status":"1","count":"1","expired":"3"},"json":true}"""),
                        Json.parseToJsonElement(body()),
                    )
                    if (++lists == 1) respond("""{"code":401,"msg":"未登录"}""") else respond(LIST_BODY)
                }
                request.url.toString() == CouponProtocol.DETAIL_URL -> {
                    assertEquals("eyJ.fixture-two", request.headers[HttpHeaders.Authorization])
                    assertEquals(Json.parseToJsonElement("""{"cardId":"coupon-fixture","json":true}"""), Json.parseToJsonElement(body()))
                    respond("""{"code":200,"data":{"destitle":"合成测试券","pic":"/images/coupon.png"}}""")
                }
                request.url.toString() == IMAGE -> {
                    assertEquals(HttpMethod.Get, request.method)
                    assertNull(request.headers[HttpHeaders.Authorization])
                    respond(image)
                }
                request.url.toString() == CouponProtocol.ACTIVATE_URL -> {
                    assertEquals(HttpMethod.Get, request.method)
                    assertNull(request.headers[HttpHeaders.Authorization])
                    respond("", HttpStatusCode.MethodNotAllowed)
                }
                request.url.encodedPath == "/cas/jwt/publicKey" -> respond(publicKey)
                else -> error("Unexpected request in synthetic coupon fixture: ${request.url}")
            }
        })
        val session = CampusSession(Account("synthetic-account", "synthetic-password", fpVisitorId = "synthetic-visitor"), MfaCoordinator(), client)
        try {
            val channel = session.channel(LoginType.COUPON, interactive = false)
            val source = CouponApi(channel, canActivate = false)
            assertFalse(source.canActivate)
            assertFailsWith<IllegalStateException> { source.activateCoupon("coupon-fixture") }
            assertFailsWith<IllegalStateException> {
                channel.send(CasRequest(CouponProtocol.ACTIVATE_URL, CouponProtocol.headers, json = "{}"), SiteCall.SUBMIT)
            }
            assertNull(source.loadImage("https://outside.invalid/coupon.png"))
            assertNull(source.loadImage(CouponProtocol.ACTIVATE_URL))
            assertEquals(0, exchanges)
            session.loginSite(LoginType.COUPON, interactive = false)
            val page = source.queryCoupons(CouponFilter.USABLE, page = 2)
            val coupon = page.records.single()
            assertEquals(73, page.total)
            assertEquals(1500L, coupon.amountFen)
            assertEquals(250L, coupon.leftAmountFen)
            assertEquals(IMAGE, coupon.imageUrl)
            assertEquals(listOf<String?>("eyJ.fixture-one", "eyJ.fixture-two"), tokens)
            assertEquals("合成测试券", source.getCouponDetail(coupon.showCardId).title)
            assertContentEquals(image, source.loadImage(coupon.imageUrl))
        } finally {
            session.close()
        }
    }

    @Test
    fun allFiltersAndFriendlyErrorsUseTheSameParser() = runBlocking {
        var response = """{"code":"200","data":{"total":0,"records":[]}}"""
        val requests = mutableListOf<CasRequest>()
        val source = CouponApi(object : SiteChannel {
            override val siteName = "加餐券"
            override val loginEpoch = 0L
            override fun token(name: String): String? = null
            override suspend fun ensureLogin(force: Boolean, staleEpoch: Long, userInitiated: Boolean, silent: Boolean) = Unit
            override suspend fun send(request: CasRequest, call: SiteCall, method: String?, followRedirects: Boolean): SiteReply {
                requests += request
                return SiteReply(200, request.url, response.encodeToByteArray())
            }
            override suspend fun image(url: String, referer: String?): ByteArray? = null
        })
        for (filter in CouponFilter.entries) {
            assertEquals(CouponPage(emptyList(), 0), source.queryCoupons(filter))
        }
        assertEquals(
            listOf(
                """{"typeId":4,"status":"0","count":"","expired":"3"}""",
                """{"typeId":4,"status":"1","count":"1","expired":"3"}""",
                """{"typeId":4,"status":"","count":"0","expired":""}""",
                """{"typeId":4,"status":"","count":"1","expired":"2"}""",
            ).map(Json::parseToJsonElement),
            requests.map { Json.parseToJsonElement(checkNotNull(it.json)).jsonObject["obj"] },
        )
        for (body in listOf("<html>fixture</html>", """{"code":403}""", """{"code":900,"msg":"令牌过期"}""")) {
            response = body
            assertFailsWith<AuthExpiredException> { source.queryCoupons(CouponFilter.AVAILABLE) }
        }
        response = """{"code":500,"msg":"合成错误"}"""
        assertEquals("合成错误", assertFails { source.queryCoupons(CouponFilter.AVAILABLE) }.message)
    }

    @Test
    fun pageKeepsTheCompleteBadgeUntilBothFiltersHaveLoaded() {
        assertEquals(HomeStat("2 个待使用", count = 17), mobileCouponSummary("2 个待使用", null, null) { 17 })
        assertEquals(HomeStat("2 个待使用"), mobileCouponSummary("2 个待使用", null, null) { null })
        assertEquals(
            HomeStat("3 个待领取", "2 个待使用", count = 5),
            mobileCouponSummary("3 个待领取", "2 个待使用", 5) { error("完整计数不应再查缓存") },
        )
        assertEquals(0, mobileCouponSummary("暂无", null, 0) { 17 }.count)
    }

    @Test
    fun foregroundAdapterUsesTheOriginalActivationAndTheCurrentAccountOnly() = runBlocking {
        withClaimFixture { fixture ->
            val epoch = fixture.accounts.state.value.epoch
            val source = fixture.accounts.coupons(epoch, interactive = true)
            val background = fixture.accounts.coupons(epoch, interactive = false)
            assertTrue(source.canActivate)
            assertFalse(background.canActivate)
            assertFailsWith<IllegalStateException> { background.activateCoupon(CARD_ID) }
            assertTrue(fixture.activations.isEmpty())
            assertEquals(0, fixture.logins)

            assertEquals(CARD_ID, source.queryCoupons(CouponFilter.AVAILABLE).records.single().showCardId)
            assertEquals("合成测试券", source.getCouponDetail(CARD_ID).title)
            assertTrue(fixture.activations.isEmpty())
            source.activateCoupon(CARD_ID)
            assertEquals(listOf("eyJ.fixture-1"), fixture.activations)
            assertEquals(1, fixture.logins)

            val started = CompletableDeferred<Unit>()
            val release = CompletableDeferred<Unit>()
            fixture.activationReply = {
                started.complete(Unit)
                release.await()
                respond("""{"code":200}""")
            }
            val inFlight = async { runCatching { source.activateCoupon(CARD_ID) } }
            try {
                withTimeout(5_000) { started.await() }
                fixture.accounts.switchTo(SECOND_ACCOUNT)
            } finally {
                release.complete(Unit)
            }
            assertIs<CancellationException>(withTimeout(5_000) { inFlight.await() }.exceptionOrNull())
            assertFailsWith<CancellationException> { source.activateCoupon(CARD_ID) }
            assertEquals(listOf("eyJ.fixture-1", "eyJ.fixture-1"), fixture.activations)
            assertEquals(1, fixture.logins)
        }
    }

    @Test
    fun activationFailuresNeverFollowRedirectsOrRenewAndReplayThePost() = runBlocking {
        withClaimFixture { fixture ->
            val epoch = fixture.accounts.state.value.epoch
            val source = fixture.accounts.coupons(epoch, interactive = true)

            suspend fun <T : Exception> checkFailure(expected: kotlin.reflect.KClass<T>, expired: Boolean) {
                source.getCouponDetail(CARD_ID)
                val attempts = fixture.activations.size
                val logins = fixture.logins
                val failure = runCatching { source.activateCoupon(CARD_ID) }.exceptionOrNull()
                assertTrue(expected.isInstance(failure), "Expected ${expected.simpleName}, got ${failure?.let { it::class.simpleName }}")
                assertEquals(attempts + 1, fixture.activations.size)
                assertEquals(logins, fixture.logins)
            }

            for (status in listOf(HttpStatusCode.Unauthorized, HttpStatusCode.Forbidden)) {
                fixture.activationReply = { respond("", status) }
                checkFailure(AuthExpiredException::class, expired = true)
            }
            for (body in listOf("""{"code":"403"}""", """{"code":900,"msg":"令牌已过期"}""", "<html>fixture</html>")) {
                fixture.activationReply = { respond(body) }
                checkFailure(AuthExpiredException::class, expired = true)
            }
            fixture.activationReply = {
                respond("", HttpStatusCode.Found, headersOf(HttpHeaders.Location, "https://login.xjtu.edu.cn/cas/login"))
            }
            checkFailure(AuthExpiredException::class, expired = true)
            for ((status, location) in listOf(
                HttpStatusCode.TemporaryRedirect to "/different-path",
                HttpStatusCode.PermanentRedirect to "https://outside.invalid/fixture",
            )) {
                fixture.activationReply = { respond("", status, headersOf(HttpHeaders.Location, location)) }
                checkFailure(IllegalStateException::class, expired = false)
            }
            fixture.activationReply = { throw IOException("synthetic disconnection") }
            checkFailure(IOException::class, expired = false)
            fixture.activationReply = { respond("""{"code":500,"msg":"合成领取失败"}""") }
            checkFailure(IllegalStateException::class, expired = false)
        }
    }

    private suspend fun withClaimFixture(test: suspend (ClaimFixture) -> Unit) {
        val originalId = AccountContext.activeAccountId
        val originalType = AccountContext.activeAccountType
        val originalEpoch = AccountContext.switchEpoch
        val fixture = ClaimFixture()
        try {
            fixture.accounts.restore()
            test(fixture)
        } finally {
            try {
                fixture.accounts.logout()
            } finally {
                AccountContext.activeAccountId = originalId
                AccountContext.activeAccountType = originalType
                AccountContext.switchEpoch = originalEpoch
            }
        }
    }

    private fun KtorAccounts.coupons(epoch: Long, interactive: Boolean): CouponSource = CouponApi(
        object : SiteChannel {
            override val siteName = LoginType.COUPON.label
            override val loginEpoch: Long
                get() = state.value.active?.accountId?.let { sessionFor(epoch, it)?.loginEpoch(LoginType.COUPON) } ?: -1L
            override fun token(name: String): String? =
                state.value.active?.accountId?.let { sessionFor(epoch, it)?.channel(LoginType.COUPON, interactive)?.token(name) }
            override suspend fun ensureLogin(force: Boolean, staleEpoch: Long, userInitiated: Boolean, silent: Boolean) {
                withAccount(epoch) { it.channel(LoginType.COUPON, interactive).ensureLogin(force, staleEpoch, userInitiated, silent) }
            }
            override suspend fun send(request: CasRequest, call: SiteCall, method: String?, followRedirects: Boolean): SiteReply =
                withAccount(epoch) { it.channel(LoginType.COUPON, interactive).send(request, call, method, followRedirects) }
            override suspend fun image(url: String, referer: String?): ByteArray? =
                withAccount(epoch) { it.channel(LoginType.COUPON, interactive).image(url, referer) }
        },
        canActivate = interactive,
    )

    private class ClaimFixture {
        var logins = 0
        val activations = mutableListOf<String>()
        var activationReply: suspend MockRequestHandleScope.() -> HttpResponseData = { respond("""{"code":200}""") }
        private var clients = 0
        private val vault = SyntheticAccountVault()
        private val store = AccountStore { vault }.apply {
            upsert(Account("synthetic-claim-first", "synthetic-password"), setActive = true)
            upsert(Account(SECOND_ACCOUNT, "synthetic-password"))
        }

        private val cookieVaults = mutableMapOf<String, SyntheticAccountVault>()
        val accounts = KtorAccounts(
            store, {}, {}, {},
            cookieStore = { cookieVaults.getOrPut(it) { SyntheticAccountVault() } },
            clientFactory = { cookies ->
            val token = "eyJ.fixture-${++clients}"
            CasClient.create(cookies, engine = MockEngine { request ->
                when (request.url.toString()) {
                    CouponLogin.buildCouponOAuthUrl() ->
                        respond("", HttpStatusCode.Found, headersOf(HttpHeaders.Location, ORG_CALLBACK))
                    ORG_CALLBACK -> respond("", HttpStatusCode.Found, headersOf(HttpHeaders.Location, RECEIVE_CALLBACK))
                    RECEIVE_CALLBACK -> respond("synthetic callback")
                    CouponProtocol.LIST_URL -> respond(LIST_BODY)
                    CouponProtocol.DETAIL_URL -> respond("""{"code":200,"data":{"destitle":"合成测试券"}}""")
                    CouponProtocol.ACTIVATE_URL -> {
                        assertEquals(HttpMethod.Post, request.method)
                        assertEquals(token, request.headers[HttpHeaders.Authorization])
                        assertEquals(CouponProtocol.headers.getValue(HttpHeaders.Origin), request.headers[HttpHeaders.Origin])
                        assertEquals(CouponProtocol.headers.getValue("Referer"), request.headers["Referer"])
                        assertEquals(CouponProtocol.headers.getValue("X-Requested-With"), request.headers["X-Requested-With"])
                        val body = assertIs<OutgoingContent.ByteArrayContent>(request.body)
                        assertEquals(ContentType.parse(CouponProtocol.headers.getValue(HttpHeaders.ContentType)), body.contentType)
                        assertEquals(
                            Json.parseToJsonElement("""{"cardId":"coupon-fixture","json":true}"""),
                            Json.parseToJsonElement(body.bytes().decodeToString()),
                        )
                        activations += token
                        activationReply()
                    }
                    else -> when (request.url.encodedPath) {
                        "/cas/jwt/publicKey" -> respond(publicKey)
                        "/sso/login" -> {
                            logins++
                            respond("{}", headers = headersOf(HttpHeaders.Authorization, "Bearer $token"))
                        }
                        else -> error("Unexpected request in synthetic coupon fixture")
                    }
                }
            })
        })
    }

    private companion object {
        const val CARD_ID = "coupon-fixture"
        const val SECOND_ACCOUNT = "synthetic-claim-second"
        const val ORG_CALLBACK = "https://org.xjtu.edu.cn/openplatform/oauth/authorizesw?code=synthetic-code"
        const val RECEIVE_CALLBACK =
            "https://egc.xjtu.edu.cn/page/cas/receiveCas.html?version=SAFT_VERSION&code=synthetic-code&userType=fixture-type&employeeNo=fixture-employee"
        const val IMAGE = "https://egc.xjtu.edu.cn/images/coupon.png"
        const val LIST_BODY = """{"code":200,"data":{"total":73,"records":[{"showCardId":"coupon-fixture","sendId":"fixture-send","tranamt":"1500","ltranamt":"250","endDate":"2099-01-14 23:59:00","pic":"/images/coupon.png"}]}}"""

        val publicKey by lazy {
            val key = KeyPairGenerator.getInstance("RSA").apply { initialize(2048) }.generateKeyPair()
            Base64.getEncoder().encodeToString(key.public.encoded)
        }
    }
}
