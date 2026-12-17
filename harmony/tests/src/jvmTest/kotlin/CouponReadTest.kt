package com.xjtu.toolbox.coupon

import com.xjtu.toolbox.account.Account
import com.xjtu.toolbox.auth.AuthExpiredException
import com.xjtu.toolbox.auth.CampusSession
import com.xjtu.toolbox.auth.CasClient
import com.xjtu.toolbox.auth.CasRequest
import com.xjtu.toolbox.auth.CouponLogin
import com.xjtu.toolbox.auth.LoginType
import com.xjtu.toolbox.auth.MfaCoordinator
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.http.ContentType
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpMethod
import io.ktor.http.HttpStatusCode
import io.ktor.http.content.OutgoingContent
import io.ktor.http.encodedPath
import io.ktor.http.headersOf
import java.security.KeyPairGenerator
import java.util.Base64
import kotlinx.coroutines.runBlocking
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
                request.url.encodedPath == "/cas/jwt/publicKey" -> respond(publicKey)
                else -> error("Unexpected request in synthetic coupon fixture")
            }
        })
        val session = CampusSession(Account("synthetic-account", "synthetic-password", fpVisitorId = "synthetic-visitor"), MfaCoordinator(), client)
        try {
            val source = CouponApiCore(
                read = { session.readCoupon(it, interactive = false) },
                image = session::readCouponImage,
            )
            assertFalse(source.canActivate)
            assertFailsWith<IllegalStateException> { source.activateCoupon("coupon-fixture") }
            assertFailsWith<IllegalArgumentException> {
                session.readCoupon(CasRequest(CouponProtocol.ACTIVATE_URL, CouponProtocol.headers, json = "{}"), false)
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
        val source = CouponApiCore(read = { requests += it; response })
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
        assertEquals(CouponSummary("2 个待使用", null, 17), CouponSummary.fromPageCounts(null, 2).preserveBadge(17))
        assertEquals(CouponSummary("3 个待领取", "2 个待使用", 5), CouponSummary.fromPageCounts(3, 2).preserveBadge(17))
        assertEquals(0, CouponSummary.fromPageCounts(0, 0).preserveBadge(17).count)
    }

    private companion object {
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
