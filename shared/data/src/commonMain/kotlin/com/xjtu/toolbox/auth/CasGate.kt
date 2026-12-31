package com.xjtu.toolbox.auth

import com.xjtu.toolbox.shared.data.l10n.SharedDataStrings
import com.xjtu.toolbox.platform.KeyValueStore
import com.xjtu.toolbox.platform.Log
import com.xjtu.toolbox.platform.elapsedRealtimeMs
import kotlinx.io.IOException

/**
 * CAS 凭据提交全局闸门（防风控 / 防封号）。
 *
 * 学校统一认证近期风控策略：同账号短时间内多平台并发登录、或登录过于频繁会被标记甚至封号。
 * 客户端侧所有「携带密码的请求」（/cas/login 表单 POST、/cas/mfa/detect）必须经过本闸门：
 *
 * 1. **全局串行**：同一时刻全 app 只允许一个凭据提交在途，多个子系统并发重登时排队，
 *    第一个成功建立 TGC 后，其余子系统走 SSO 免密通过，不再重复提交密码。
 * 2. **最小间隔**：相邻两次凭据提交至少间隔 [MIN_INTERVAL_MS]，把突发登录平滑成串行慢速流。
 * 3. **失败退避**：连续失败 ≥3 次后指数退避（30s 起，封顶 10 分钟），阻断「失败→立刻重试」
 *    的风控触发模式。任何一次成功即清零。
 * 4. **拒过的密码不再交**：统一认证明确拒过的「账号 + 密码」（[markRejected]）再提交时直接拦下，
 *    避免后台保活/重登用错误密码反复撞认证接口；换了密码、或用户在登录界面亲手确认（[confirmByUser]）才放行。
 *    按凭据记、不按会话对象记：后台任务临时建的会话实例也遵守同一份名单。
 * 5. **要用户亲自验证的账号，后台不交密码**：统一认证要短信验证时按账号记下（[markVerificationRequired]），
 *    之后各站点的后台登录都不再提交密码（探测验证的 mfa/detect 本身就带密码），用户在前台登录成功后解除。
 *
 * 2、3、4、5 各记各的：密码间隔与退避看提交，被拒和待验证看账号；站点登录失败的冷却在站点层，数据多久刷一次在首页，
 * 都不和这里共用计时。[persistIn] 之后，3、4、5 跨进程重启有效。
 *
 * 注意：SSO 复用（GET cas/login 且 TGC 有效直接 302）**不经过**本闸门——那类请求不带密码，
 * 不会触发风控，限制它们只会拖慢体验。
 */
object CasGate {
    private const val TAG = "CasGate"

    /**
     * 间隔平滑是**自适应**的：
     * - 上一次凭据提交成功（consecutiveFailures == 0）→ [MIN_INTERVAL_OK_MS]。
     *   风控针对的是「短时间大量失败提交」这种撞库形态，正常成功登录之间不需要秒级静默；
     *   全局串行本身已经杜绝了并发爆发。
     * - 一旦出现失败 → 立刻回到 [MIN_INTERVAL_FAIL_MS]，叠加 ≥3 次后的指数退避。
     */
    private const val MIN_INTERVAL_OK_MS = 800L
    private const val MIN_INTERVAL_FAIL_MS = 4_000L
    private const val BACKOFF_BASE_MS = 30_000L
    internal const val BACKOFF_MAX_MS = 10 * 60_000L
    private const val FAILURE_THRESHOLD = 3

    /** 公平锁：先到先得，避免某个子系统饿死。 */
    private val lock = CasLock(true)

    /** 存闸门状态的加密存储名。 */
    const val STORE_NAME = "cas_gate"

    private var state = CasGateState()
    private var lastPostAt = 0L

    /** 各端启动时调一次，把被拒标记、待验证标记和退避截止时间存进加密存储。[open] 在第一次用到时才调。 */
    fun persistIn(open: () -> KeyValueStore) = state.persistIn(open)

    /** 换一份全新的状态。只给测试用。 */
    internal fun resetForTest(fresh: CasGateState = CasGateState()) {
        state = fresh
        lastPostAt = 0L
    }

    /** 统一认证明确拒绝了这组账号密码。 */
    fun markRejected(username: String, password: String) = state.markRejected(username, password)

    /**
     * 用户亲手提交了这组密码（登录、加账号、改密），各端共用这一条规则：被拒过的也放行一次，去统一认证实际验一遍——
     * 被拒可能是别的原因误判，学校那边也可能刚把密码改成了这个。
     * 放行后又被拒的，本进程内不再放行同一组，返回 false；免得同一个错密码被反复提交、招来限流锁号。
     */
    fun confirmByUser(username: String, password: String): Boolean = state.confirm(username, password)

    /** 统一认证要这个账号做短信验证。前台登录成功之前，后台不再为它提交密码。 */
    fun markVerificationRequired(username: String) = state.markNeedsVerification(username)

    /** 这个账号是不是在等用户亲自完成短信验证。 */
    fun needsVerification(username: String?): Boolean = username != null && state.needsVerification(username)

    /** 删账号时清掉它存在本机的标记。 */
    fun eraseSaved(accountSuffix: String) = state.eraseSaved(accountSuffix)

    private fun isRejected(credential: Pair<String, String>?): Boolean =
        credential != null && state.isRejected(credential.first, credential.second)

    /** 被闸门拒绝（熔断 / 退避期内）。调用方不应将其当作普通网络错误重试。 */
    open class ThrottledException(message: String) : IOException(message), com.xjtu.toolbox.error.CampusAuthenticationBlocked

    /** 这组密码已经被统一认证拒过，没有再提交。 */
    class RejectedException(message: String) : ThrottledException(message)

    /** 账号在等短信验证，后台没有提交密码。登录流程把它换成带站点名的 [MfaRequiredException]。 */
    class VerificationRequiredException : IOException("账号需要短信验证，后台没有提交密码") // l10n-ignore

    /**
     * 在闸门保护下执行一次「携带密码的认证请求」。
     * 会阻塞当前线程做间隔平滑（调用方均在 IO 线程，安全）。
     *
     * @param sameFlow true 表示本次提交与上一次提交属于**同一登录流程**
     *（如 mfa/detect 之后紧跟的登录表单 POST——浏览器也是连续发出的两个请求）。
     * 同流程内不再做间隔平滑，只保留串行 + 熔断/退避检查；
     * 最小间隔仅约束两次**独立登录流程**之间的节奏。
     * @param background 用户没有在等的登录。账号要短信验证时直接拦下，见 [markVerificationRequired]。
     * [block] 里就应把响应读完并记下「要短信验证」：出了锁再记，排在后面的后台登录已经又交了一次密码。
     */
    @Throws(ThrottledException::class, VerificationRequiredException::class)
    fun <T> withCredentialPost(
        credential: Pair<String, String>?,
        sameFlow: Boolean = false,
        client: CasClient? = null,
        background: Boolean = false,
        block: () -> T,
    ): T {
        checkAllowed(credential, background)
        lock.lock(client)
        try {
            checkAllowed(credential, background) // 等锁期间状态可能已变化（他人失败触发退避）
            val minInterval = if (state.failureCount() == 0) MIN_INTERVAL_OK_MS else MIN_INTERVAL_FAIL_MS
            val sinceLast = elapsedRealtimeMs() - lastPostAt
            if (!sameFlow && sinceLast in 0 until minInterval) {
                val wait = minInterval - sinceLast
                Log.d(TAG, "spacing credential post by ${wait}ms")
                casPause(wait, client)
                checkAllowed(credential, background) // 上一次提交的结果可能在这段间隔里才记下
            }
            lastPostAt = elapsedRealtimeMs()
            return block()
        } finally {
            lock.unlock()
        }
    }

    /**
     * 当前是否被闸门挡着，被挡的话给出人话原因；没被挡返回 null。
     *
     * 和 [checkAllowed] 的区别是**不抛异常**。给后台批量任务用：与其让它们一个个去撞锁、
     * 每个等满间隔、最后全部失败，不如开跑前先问一句，被挡就整轮不跑。
     * 账号在等短信验证不算被挡：不用密码的取数和免密登录还能做，见 [needsVerification]。
     */
    fun blockedReason(credential: Pair<String, String>?): String? {
        if (isRejected(credential)) return SharedDataStrings.current.authPasswordInvalidPaused
        val remain = state.backoffRemainingMs()
        return if (remain > 0) SharedDataStrings.current.authLoginBackoff((remain + 999) / 1000) else null
    }

    private fun checkAllowed(credential: Pair<String, String>?, background: Boolean) {
        if (isRejected(credential)) {
            throw RejectedException(SharedDataStrings.current.authPasswordInvalidProtect)
        }
        if (background && needsVerification(credential?.first)) throw VerificationRequiredException()
        val remain = state.backoffRemainingMs()
        if (remain > 0) {
            throw ThrottledException(SharedDataStrings.current.authLoginTooFrequent((remain + 999L) / 1000L))
        }
    }

    /**
     * 凭据提交后认证成功时调用：清空失败计数与退避，这个账号被拒过的标记也一并清掉。
     * [background] 为 false 时同时解除「要短信验证」。
     */
    fun recordSuccess(username: String? = null, background: Boolean = false) = state.succeeded(username, background)

    /** 凭据提交后认证失败（错密 / CAS 拒绝）时调用：累计失败并按需进入退避。网络失败不要调。 */
    fun recordFailure() {
        val backoff = state.failed(::backoffFor)
        if (backoff > 0) Log.w(TAG, "consecutive failures=${state.failureCount()}, backing off ${backoff / 1000}s")
    }

    internal fun backoffFor(failures: Int): Long {
        if (failures < FAILURE_THRESHOLD) return 0L
        val shift = (failures - FAILURE_THRESHOLD).coerceAtMost(5)
        return (BACKOFF_BASE_MS shl shift).coerceAtMost(BACKOFF_MAX_MS)
    }
}
