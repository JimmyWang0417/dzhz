package com.xjtu.toolbox.qrlogin

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertTrue

class CasQrLoginTest {
    private val code = "https://login.xjtu.edu.cn/cas/qr/scan/TICKET-1?locale=zh"

    private class Fake(val reply: (CasQrLogin.Request) -> CasQrLogin.Response) : CasQrLogin.Transport {
        val sent = mutableListOf<CasQrLogin.Request>()
        override suspend fun execute(request: CasQrLogin.Request): CasQrLogin.Response {
            sent += request
            return reply(request)
        }
    }

    @Test
    fun scansThenConfirmsOnce() = runTest {
        val transport = Fake { CasQrLogin.Response(200, if (it.confirm) """{"code":0,"data":{"success":true}}""" else "") }
        val scan = assertIs<CasQrLogin.Result.Scanned>(CasQrLogin.markScanned(transport, " $code "))
        assertEquals(listOf("scan", "authorize"), transport.sent.map { it.url.substringAfter("/qr/").substringBefore('/') })
        assertTrue(transport.sent.all { it.headers["User-Agent"].orEmpty().endsWith(" SuperApp") && !it.confirm })

        assertIs<CasQrLogin.Result.Success>(scan.confirm())
        assertEquals("https://login.xjtu.edu.cn/cas/qr/auth/TICKET-1", transport.sent.last().url)
        assertTrue(transport.sent.last().confirm)
        assertIs<CasQrLogin.Result.Failed>(scan.confirm())
        assertEquals(3, transport.sent.size, "同一个码不重放")
    }

    @Test
    fun onlyTheScanStepDecidesWhetherTheCodeWorks() = runTest {
        assertIs<CasQrLogin.Result.Expired>(CasQrLogin.markScanned(Fake { CasQrLogin.Response(404) }, code))
        assertIs<CasQrLogin.Result.Failed>(CasQrLogin.markScanned(Fake { CasQrLogin.Response(200, loginRequired = true) }, code))
        val unavailable = Fake { CasQrLogin.Response(500) }
        assertIs<CasQrLogin.Result.Failed>(CasQrLogin.markScanned(unavailable, code))
        assertEquals(1, unavailable.sent.size)
        val confirmPageDown = Fake { CasQrLogin.Response(if ("/authorize/" in it.url) 500 else 200) }
        assertIs<CasQrLogin.Result.Scanned>(CasQrLogin.markScanned(confirmPageDown, code))
    }

    @Test
    fun leavingThePageIsNotAFailure() = runTest {
        assertFailsWith<CancellationException> { CasQrLogin.markScanned(Fake { throw CancellationException("离开") }, code) }
        assertIs<CasQrLogin.Result.Failed>(CasQrLogin.markScanned(Fake { error("断网") }, code))
    }

    @Test
    fun otherLinksAreNotLoginCodes() = runTest {
        for (other in listOf("http://rg.lib.xjtu.edu.cn:8086/qavail/?seat=056&sp=north4southwest", "https://login.xjtu.edu.cn.evil.com/cas/qr/scan/a", "随便一段文字")) {
            assertFalse(CasQrLogin.isXjtuQrLogin(other), other)
        }
        for (other in listOf(
            "http://login.xjtu.edu.cn/cas/qr/scan/TICKET-1",
            "https://login.xjtu.edu.cn/cas/qr/scan/a%3D+b=",
            "http://login.xjtu.edu.cn/cas/qr/scan/a%3D+b=",
            "https://LOGIN.xjtu.edu.cn/cas/v2/qr/scan/TICKET-1#x",
            "https://login.xjtu.edu.cn/cas/qr/TICKET-1/",
        )) {
            assertFalse(CasQrLogin.isXjtuQrLogin(other), other)
        }
        for (same in listOf(code, "https://LOGIN.xjtu.edu.cn:443/cas/qr/scan/TICKET-1/", "https://login.xjtu.edu.cn/cas/qr/scan/a_~.b")) {
            assertTrue(CasQrLogin.isXjtuQrLogin(same), same)
        }
        assertFalse(CasQrLogin.isXjtuQrLogin("https://login.xjtu.edu.cn/cas/login?service=qr"))
    }
}
