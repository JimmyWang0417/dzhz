package com.xjtu.toolbox.inbox

import com.xjtu.toolbox.auth.MfaRequiredException
import com.xjtu.toolbox.auth.SilentReAuth
import com.xjtu.toolbox.home.HomeRefreshPolicy
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.runBlocking
import java.io.IOException
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlin.time.Clock
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Instant

/** 首页每刷新一轮就静默拉一次收纳：失败之后要歇够再连，用户自己刷新不受影响。 */
class SchoolInboxSilentRetryTest {
    private var now = Instant.parse("2026-12-17T04:00:00Z")
    private var fetchedAt = 0L
    private var failedAt = 0L
    private var connects = 0
    private var online = true
    private var loginError: Exception = IOException("login failed")
    private val reAuthSilently = mutableListOf<Boolean>()

    private val core = SchoolInboxCore(object : SchoolInboxStorage {
        override fun schoolFetchedAt(account: String?) = fetchedAt
        override fun schoolFailedAt(account: String?) = failedAt
        override fun setSchoolFailedAt(at: Long, account: String?) { failedAt = at }
        override fun post(items: List<InboxItem>, account: String?) = Unit
        override fun setSchoolFetchedAt(at: Long, account: String?) { fetchedAt = at }
        override fun setTodos(category: String, items: List<InboxItem>, account: String?) = Unit
        override fun todos(category: String, account: String?) = emptyList<InboxItem>()
    }, object : Clock {
        override fun now() = this@SchoolInboxSilentRetryTest.now
    })

    /** [transport] 为 null 时连站点都登不上。每一轮首页刷新都会新建一个源。 */
    private fun round(silent: Boolean, transport: SchoolInboxTransport? = null) = runBlocking {
        val source = SchoolInboxSource(
            connect = { _, _ ->
                connects++
                reAuthSilently += currentCoroutineContext()[SilentReAuth] != null
                transport ?: throw loginError
            },
            dispatcher = Dispatchers.Unconfined,
            silent = silent,
            core = core,
            online = { online },
        )
        runCatching { source.refresh("a") }
        source.isDue("a", now.toEpochMilliseconds())
    }

    @Test
    fun `登录失败后歇半小时，期间不再连`() {
        assertFalse(round(silent = true))
        repeat(3) { round(silent = true) }
        assertEquals(1, connects)

        now += (HomeRefreshPolicy.FAILURE_RETRY_MS - 1).milliseconds
        round(silent = true)
        assertEquals(1, connects)
        now += 1.milliseconds
        round(silent = true)
        assertEquals(2, connects)
    }

    @Test
    fun `连上了但没拿到消息也算失败`() {
        val broken = SchoolInboxTransport { SchoolInboxResponse(502, "") }
        round(silent = true, broken)
        round(silent = true, broken)
        assertEquals(1, connects)
    }

    @Test
    fun `用户自己刷新不受退避影响`() {
        round(silent = true)
        assertTrue(round(silent = false))
        round(silent = false)
        assertEquals(3, connects)
        assertEquals(listOf(true, false, false), reAuthSilently, "后台那次取数途中重登也要静默")
    }

    @Test
    fun `等短信验证不歇半小时，验证完下一轮就取`() {
        loginError = MfaRequiredException("一网通办")
        assertTrue(round(silent = true))
        val expired = SchoolInboxTransport { throw MfaRequiredException("一网通办") }
        assertTrue(round(silent = true, expired), "取到一半要重新登录的也一样")
        round(silent = true)
        assertEquals(3, connects)
    }

    @Test
    fun `没网时失败不记，网络回来就能再试`() {
        online = false
        assertTrue(round(silent = true))
        online = true
        round(silent = true)
        assertEquals(2, connects)
    }
}
