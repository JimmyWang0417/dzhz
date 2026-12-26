package com.xjtu.toolbox.account

import com.xjtu.toolbox.auth.AccountType

import kotlin.concurrent.atomics.AtomicLong
import kotlin.concurrent.atomics.ExperimentalAtomicApi
import kotlin.concurrent.Volatile

const val DEMO_ACCOUNT_ID = "local:demo-student"
const val DEMO_STUDENT_ID = "8073686573"
/** A local row handle. It is never written to the campus account store or sent to a server. */
val Account.isDemoAccount: Boolean get() = accountId == DEMO_ACCOUNT_ID

/** 进程级账号上下文。 */
@OptIn(ExperimentalAtomicApi::class)
object AccountContext {
    @Volatile
    var activeAccountId: String? = null

    /** 正在添加、还没登录成功的账号。登录失败会清掉它名下新产生的数据，原有的东西不能先搬过去。 */
    @Volatile
    var unverifiedAccountId: String? = null
        private set

    /** [block] 期间 [accountId] 算「还没登录成功」。 */
    suspend fun <T> verifying(accountId: String, block: suspend () -> T): T {
        unverifiedAccountId = accountId
        return try { block() } finally { unverifiedAccountId = null }
    }

    /**
     * 每切一次账号命名空间加一（见 SessionManager.reconfigureForAccount）；进行中的登录据此发现账号已经换了。
     *
     * 生产代码递增必须经 [advanceSwitchEpoch]：前台与后台 headless 持有**两个** SessionManager 实例，
     * 各自在实例私有的 accountStateLock 里推进这份全局代数，`++` 的读改写跨实例不互斥——
     * 丢一次递增等于代数回退，旧账号的快照会重新通过等值校验（CodeRabbit 八轮）。
     * 计数本体是 [AtomicLong]（commonMain 全目标可用，wasmJs 没有 `synchronized`）：
     * 递增即原子读改写；读写带 volatile 语义。`public set` 仅为测试注入保留。
     */
    var switchEpoch: Long
        get() = switchEpochCounter.load()
        set(value) = switchEpochCounter.store(value)

    private val switchEpochCounter = AtomicLong(0L)

    /** 原子推进账号代数并返回推进后的值。 */
    fun advanceSwitchEpoch(): Long = switchEpochCounter.addAndFetch(1L)

    /** 当前激活账号的身份（本科 / 研究生）。 */
    @Volatile
    var activeAccountType: AccountType = AccountType.UNDERGRADUATE

    /** 用于文件名/SharedPreferences 名的安全化账号后缀（当前激活账号）。 */
    fun safeSuffix(): String = suffixFor(activeAccountId)

    /** 保留既有的字母数字键；避免复用旧的有损键（如 a-b 与 a_b 会冲突）。 */
    fun scheduleSuffix(accountId: String?): String = when {
        accountId.isNullOrEmpty() -> "default"
        accountId.all { it in 'a'..'z' || it in 'A'..'Z' || it in '0'..'9' } -> "_$accountId"
        else -> "v2_" + com.xjtu.toolbox.platform.base64UrlEncode(accountId.encodeToByteArray())
    }

    /** 指定账号的后缀。 */
    fun suffixFor(accountId: String?): String {
        val id = accountId ?: return "default"
        return "_" + id.replace(Regex("[^a-zA-Z0-9]"), "_")
    }
}
