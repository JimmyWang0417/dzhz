package com.xjtu.toolbox.auth

import com.xjtu.toolbox.account.AccountContext
import com.xjtu.toolbox.platform.KeyValueStore
import com.xjtu.toolbox.platform.Log
import com.xjtu.toolbox.platform.deviceBootId
import com.xjtu.toolbox.platform.elapsedRealtimeMs
import com.xjtu.toolbox.platform.synchronizedBlock
import com.xjtu.toolbox.util.toHex
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlin.time.Clock

/**
 * [CasGate] 记下的事：哪些密码被拒过、哪些账号要用户亲自验证、失败退避到什么时候。
 *
 * 内存里的一份随时可用；调过 [persistIn] 之后同时落进加密存储，进程重启后接着算。
 * 密码只存带账号的 SHA-256 指纹，存储里也不出现学号。读写存储失败时只用内存，不影响登录。
 */
internal class CasGateState(
    private val wallMs: () -> Long = { Clock.System.now().toEpochMilliseconds() },
    private val elapsedMs: () -> Long = ::elapsedRealtimeMs,
    private val bootId: () -> String? = ::deviceBootId,
) {
    @Serializable
    private data class AccountRecord(
        val rejected: List<String> = emptyList(),
        val needsVerification: Boolean = false,
    )

    /**
     * 退避同时记两个截止时刻：[untilElapsedMs] 不受改系统时间影响，但只在同一次开机（[bootId]）内有意义；
     * [untilWallMs] 跨得过重启，但会随系统时间变。读回时取较晚的一个，最多等满 [durationMs]。
     */
    @Serializable
    private data class BackoffRecord(
        val failures: Int = 0,
        val durationMs: Long = 0L,
        val untilWallMs: Long = 0L,
        val untilElapsedMs: Long = 0L,
        val bootId: String? = null,
    )

    private val guard = Any()
    private var openStore: (() -> KeyValueStore)? = null

    private val accounts = mutableMapOf<String, AccountRecord>()
    private val loadedAccounts = mutableSetOf<String>()

    /** 后台登录成功时存储读不出来的账号：那之前存下的「被拒」都已作废，读回来时丢掉。 */
    private val provenBeforeLoad = mutableSetOf<String>()
    private var backoffLoaded = false

    /** 本进程里用户亲手确认过的密码。确认过又被拒的，不再放行第二次。 */
    private val confirmed = mutableMapOf<String, Set<String>>()

    /** 被拒过、但用户亲手确认要再验一次的那组密码；再被拒就收回。 */
    private val passes = mutableMapOf<String, String>()

    private var failures = 0
    private var backoffUntil = 0L

    private fun <T> locked(block: () -> T): T = synchronizedBlock(guard, block)

    /** 传入的函数在第一次用到时才调，启动时不读盘。 */
    fun persistIn(opener: () -> KeyValueStore) = locked {
        openStore = opener
        loadedAccounts.clear()
        backoffLoaded = false
    }

    /** 连续失败次数。只数统一认证明确回绝的，网络失败不计。 */
    fun failureCount(): Int = locked {
        loadBackoff()
        failures
    }

    fun backoffRemainingMs(): Long = locked {
        loadBackoff()
        (backoffUntil - elapsedMs()).coerceAtLeast(0L)
    }

    fun isRejected(username: String, password: String): Boolean = locked {
        val hash = fingerprint(username, password)
        hash in load(username).rejected && passes[username] != hash
    }

    fun markRejected(username: String, password: String) = locked {
        val hash = fingerprint(username, password)
        if (passes[username] == hash) passes.remove(username)
        val record = load(username)
        save(username, record.copy(rejected = (record.rejected - hash + hash).takeLast(MAX_REJECTED)))
    }

    /** 见 [CasGate.confirmByUser]。 */
    fun confirm(username: String, password: String): Boolean = locked {
        val hash = fingerprint(username, password)
        val rejected = hash in load(username).rejected
        val before = confirmed[username].orEmpty()
        if (rejected && hash in before) return@locked false
        confirmed[username] = before + hash
        if (rejected) passes[username] = hash
        true
    }

    fun needsVerification(username: String): Boolean = locked { load(username).needsVerification }

    fun markNeedsVerification(username: String) = locked {
        val record = load(username)
        if (!record.needsVerification) save(username, record.copy(needsVerification = true))
    }

    /** 统一认证认了这组账号密码。[background] 的成功不解除「要用户亲自验证」。 */
    fun succeeded(username: String?, background: Boolean) = locked {
        loadBackoff()
        val nothingSaved = backoffLoaded && failures == 0
        failures = 0
        backoffUntil = 0L
        // 存储刚才没读出来时也照样删，并从这里起以内存为准，免得它恢复后又把旧的退避带回来
        backoffLoaded = true
        if (!nothingSaved) write(BACKOFF_KEY, null)
        if (username != null) {
            confirmed.remove(username)
            passes.remove(username)
            val record = load(username)
            val next = AccountRecord(needsVerification = background && record.needsVerification)
            val loaded = username in loadedAccounts
            when {
                // 存储没读出来，不知道里面有没有「要用户亲自验证」。后台的成功解除不了它，只改内存，不去覆盖
                background && !loaded -> {
                    accounts[username] = next
                    provenBeforeLoad += username
                }
                record != next || !loaded -> save(username, next)
            }
        }
    }

    /** 统一认证回绝了一次。[backoffFor] 按累计次数给出要停多久，0 表示还不用停。返回这次停多久。 */
    fun failed(backoffFor: (failures: Int) -> Long): Long = locked {
        loadBackoff()
        val duration = backoffFor(++failures)
        if (duration > 0L) backoffUntil = elapsedMs() + duration
        saveBackoff(duration)
        duration
    }

    /** 删账号时清掉存着的那份。内存里的留到进程结束，删了马上重加也不会把同一个错密码再交一遍。 */
    fun eraseSaved(accountSuffix: String) = locked { write(accountKey(accountSuffix), null) }

    private fun load(username: String): AccountRecord {
        val held = accounts[username] ?: AccountRecord()
        val opener = openStore
        if (opener == null || username in loadedAccounts) return held
        val raw = runCatching { opener().getString(accountKey(AccountContext.suffixFor(username))) }
            .onFailure { Log.w(TAG, "gate state unreadable: ${it.message}") }
            .getOrElse { return held }
        val saved = decode<AccountRecord>(raw) ?: AccountRecord()
        // 成功之后才被拒的在内存里，照样留着
        val outdated = username in provenBeforeLoad
        val record = AccountRecord(
            rejected = ((if (outdated) emptyList() else saved.rejected) + held.rejected).distinct().takeLast(MAX_REJECTED),
            needsVerification = saved.needsVerification || held.needsVerification,
        )
        // 顺便把存着的也改掉，不然重启后又被拦下
        if (outdated) save(username, record)
        loadedAccounts += username
        accounts[username] = record
        return record
    }

    private fun save(username: String, record: AccountRecord) {
        accounts[username] = record
        // 从这里起以内存为准：刚清掉的标记不能再被存储里没删成的旧值带回来
        loadedAccounts += username
        provenBeforeLoad -= username
        write(
            accountKey(AccountContext.suffixFor(username)),
            if (record == AccountRecord()) null else json.encodeToString(record),
        )
    }

    private fun loadBackoff() {
        val opener = openStore
        if (opener == null || backoffLoaded) return
        val raw = runCatching { opener().getString(BACKOFF_KEY) }
            .onFailure { Log.w(TAG, "gate backoff unreadable: ${it.message}") }
            .getOrElse { return }
        backoffLoaded = true
        val saved = decode<BackoffRecord>(raw) ?: return
        val duration = saved.durationMs.coerceIn(0L, CasGate.BACKOFF_MAX_MS)
        val now = elapsedMs()
        val wallLeft = saved.untilWallMs - wallMs()
        val boot = bootId()
        // 开机时长比记录时还短，肯定重启过；没变短也可能是重启后又开了很久，再比开机标识。有的系统给不出标识，只看时长
        val sameBoot = now >= saved.untilElapsedMs - saved.durationMs &&
            (boot == null || saved.bootId == null || boot == saved.bootId)
        val elapsedLeft = if (sameBoot) saved.untilElapsedMs - now else 0L
        val left = maxOf(wallLeft, elapsedLeft).coerceIn(0L, duration)
        failures = maxOf(failures, saved.failures)
        backoffUntil = maxOf(backoffUntil, now + left)
        // 系统时间被往回调过：按现在的时间重记，不然每次重启都要从头等一遍
        if (wallLeft > duration) saveBackoff(duration, left)
    }

    private fun saveBackoff(durationMs: Long, leftMs: Long = durationMs) = write(
        BACKOFF_KEY,
        json.encodeToString(BackoffRecord(failures, durationMs, wallMs() + leftMs, elapsedMs() + leftMs, bootId())),
    )

    private fun write(key: String, value: String?) {
        val opener = openStore ?: return
        runCatching { opener().putStringDurably(key, value) }
            .onFailure { Log.w(TAG, "gate state not saved: ${it.message}") }
    }

    private inline fun <reified T> decode(raw: String?): T? =
        raw?.let { runCatching { json.decodeFromString<T>(it) }.getOrNull() }

    private fun fingerprint(username: String, password: String): String =
        casSha256("$username\n$password".encodeToByteArray()).toHex()

    private fun accountKey(suffix: String): String =
        "account_" + casSha256(suffix.encodeToByteArray()).toHex().take(32)

    private companion object {
        const val TAG = "CasGate"
        const val BACKOFF_KEY = "backoff"
        const val MAX_REJECTED = 5
        val json = Json { ignoreUnknownKeys = true }
    }
}
