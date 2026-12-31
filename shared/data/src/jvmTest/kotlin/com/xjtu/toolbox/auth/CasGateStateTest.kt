package com.xjtu.toolbox.auth

import com.xjtu.toolbox.account.AccountContext
import com.xjtu.toolbox.platform.KeyValueStore
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** 闸门状态的落盘：同一份存储上另建一个 [CasGateState] 就是「进程重启」。 */
class CasGateStateTest {
    private val store = MemoryStore()
    private var wall = 1_800_000_000_000L
    private var elapsed = 5_000_000L
    private var boot: String? = "boot-1"

    private fun process() = CasGateState({ wall }, { elapsed }, { boot }).apply { persistIn { store } }

    private fun CasGateState.failUntilBackoff(): Long {
        repeat(2) { assertEquals(0L, failed(CasGate::backoffFor)) }
        return failed(CasGate::backoffFor)
    }

    private fun pass(ms: Long) {
        wall += ms
        elapsed += ms
    }

    @Test
    fun `重启后仍认得被拒过的密码，存储里没有明文和学号`() {
        process().markRejected("2200000001", "wrong-secret")

        val restarted = process()
        assertTrue(restarted.isRejected("2200000001", "wrong-secret"))
        assertFalse(restarted.isRejected("2200000001", "fixed"), "换了密码不受影响")
        assertFalse(restarted.isRejected("2200000002", "wrong-secret"))
        val saved = store.values.entries.joinToString()
        assertFalse("wrong-secret" in saved, saved)
        assertFalse("2200000001" in saved, saved)
    }

    @Test
    fun `重启后用户亲手确认可以再验一次，后台不行`() {
        process().apply {
            confirm("2200000001", "same")
            markRejected("2200000001", "same")
        }
        val restarted = process()
        assertTrue(restarted.isRejected("2200000001", "same"))
        assertTrue(restarted.confirm("2200000001", "same"))
        assertFalse(restarted.isRejected("2200000001", "same"))

        assertTrue(process().isRejected("2200000001", "same"), "还没验出结果进程就没了，后台仍不能交")
    }

    @Test
    fun `登录成功后存着的标记也清掉`() {
        process().apply {
            markRejected("2200000001", "old")
            markNeedsVerification("2200000001")
            failUntilBackoff()
            succeeded("2200000001", background = false)
        }
        assertTrue(store.values.isEmpty(), store.values.toString())
        val restarted = process()
        assertFalse(restarted.isRejected("2200000001", "old"))
        assertFalse(restarted.needsVerification("2200000001"))
        assertEquals(0L, restarted.backoffRemainingMs())
        assertEquals(0, restarted.failureCount())
    }

    @Test
    fun `删账号时清掉存着的标记`() {
        val state = process()
        state.markRejected("2200000001", "old")
        state.eraseSaved(AccountContext.suffixFor("2200000001"))
        assertTrue(store.values.isEmpty())
    }

    @Test
    fun `待验证标记跨重启有效，后台成功不解除`() {
        process().markNeedsVerification("2200000001")
        val restarted = process()
        assertTrue(restarted.needsVerification("2200000001"))
        restarted.succeeded("2200000001", background = true)
        assertTrue(process().needsVerification("2200000001"))
        restarted.succeeded("2200000001", background = false)
        assertFalse(process().needsVerification("2200000001"))
    }

    @Test
    fun `退避跨进程接着算，失败次数也接着累计`() {
        val backoff = process().failUntilBackoff()
        pass(10_000L)

        val restarted = process()
        assertEquals(backoff - 10_000L, restarted.backoffRemainingMs())
        pass(backoff)
        assertEquals(0L, restarted.backoffRemainingMs())
        assertEquals(backoff * 2, process().failed(CasGate::backoffFor), "再失败一次应当停得更久")
    }

    @Test
    fun `设备重启后按系统时间接着退避`() {
        val backoff = process().failUntilBackoff()
        wall += 10_000L
        elapsed = 500L
        assertEquals(backoff - 10_000L, process().backoffRemainingMs())
    }

    @Test
    fun `重启后开机时长又超过记录时，不把上次开机的截止时刻算进来`() {
        elapsed = 60_000L
        process().failUntilBackoff()
        wall += 24 * 60 * 60_000L
        elapsed = 70_000L
        boot = "boot-2"
        assertEquals(0L, process().backoffRemainingMs())
    }

    @Test
    fun `登录成功时存储读不出来，恢复后也不带回旧标记`() {
        process().apply {
            markNeedsVerification("2200000001")
            failUntilBackoff()
        }
        store.readable = false
        val restarted = process()
        restarted.succeeded("2200000001", background = false)
        store.readable = true
        assertFalse(restarted.needsVerification("2200000001"))
        assertEquals(0L, restarted.backoffRemainingMs())
        assertTrue(store.values.isEmpty(), store.values.toString())
    }

    @Test
    fun `存储读不出来时，后台的成功不会删掉待验证标记`() {
        process().markNeedsVerification("2200000001")
        store.readable = false
        val restarted = process()
        restarted.succeeded("2200000001", background = true)
        store.readable = true
        assertTrue(restarted.needsVerification("2200000001"))
    }

    @Test
    fun `存储读不出来时后台登录成功，恢复后不再拦下这组密码`() {
        process().apply {
            markRejected("2200000001", "same")
            markNeedsVerification("2200000001")
        }
        store.readable = false
        val restarted = process()
        restarted.succeeded("2200000001", background = true)
        store.readable = true
        assertFalse(restarted.isRejected("2200000001", "same"))
        assertTrue(restarted.needsVerification("2200000001"), "待验证的标记照留")
        assertFalse(process().isRejected("2200000001", "same"), "再重启也不拦")
        assertTrue(process().needsVerification("2200000001"))
    }

    @Test
    fun `后台登录成功之后才被拒的密码，存储恢复后仍然拦下`() {
        process().markRejected("2200000001", "old")
        store.readable = false
        val restarted = process()
        restarted.succeeded("2200000001", background = true)
        restarted.markRejected("2200000001", "later")
        store.readable = true
        assertTrue(restarted.isRejected("2200000001", "later"))
        assertFalse(restarted.isRejected("2200000001", "old"))
    }

    @Test
    fun `把系统时间往后调跳不过退避`() {
        val backoff = process().failUntilBackoff()
        wall += 24 * 60 * 60_000L
        elapsed += 1_000L
        assertEquals(backoff - 1_000L, process().backoffRemainingMs())
    }

    @Test
    fun `把系统时间往回调最多等满一次退避`() {
        val backoff = process().failUntilBackoff()
        wall -= 24 * 60 * 60_000L
        elapsed = 500L // 同时重启过，只能看系统时间
        assertEquals(backoff, process().backoffRemainingMs())

        pass(backoff / 2)
        assertEquals(backoff / 2, process().backoffRemainingMs(), "再重启也接着算，不从头等")
        pass(backoff / 2)
        assertEquals(0L, process().backoffRemainingMs())
    }

    @Test
    fun `存储读写失败时只用内存`() {
        val state = CasGateState({ wall }, { elapsed }).apply { persistIn { error("unavailable") } }
        state.markRejected("2200000001", "wrong")
        assertTrue(state.isRejected("2200000001", "wrong"))
        assertTrue(state.failUntilBackoff() > 0L)
        assertTrue(state.backoffRemainingMs() > 0L)
        state.succeeded("2200000001", background = false)
        assertFalse(state.isRejected("2200000001", "wrong"))
    }

    private class MemoryStore : KeyValueStore {
        val values = mutableMapOf<String, String>()
        var readable = true
        override fun getString(key: String): String? = if (readable) values[key] else error("unavailable")
        override fun putString(key: String, value: String?) {
            if (value == null) values.remove(key) else values[key] = value
        }
        override fun getBoolean(key: String, default: Boolean) = values[key]?.toBoolean() ?: default
        override fun putBoolean(key: String, value: Boolean) = putString(key, value.toString())
        override fun getInt(key: String, default: Int) = values[key]?.toInt() ?: default
        override fun putInt(key: String, value: Int) = putString(key, value.toString())
        override fun getStringSet(key: String): Set<String>? = null
        override fun putStringSet(key: String, value: Set<String>) = Unit
        override fun remove(key: String) { values.remove(key) }
        override fun contains(key: String) = key in values
        override fun clear() = values.clear()
    }
}
