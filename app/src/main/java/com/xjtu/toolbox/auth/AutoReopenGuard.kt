package com.xjtu.toolbox.auth

/**
 * 登录失效后「退回 → 重登 → 自动重开」的次数闸：同一页在 [windowMs] 内只自动重开一次。
 *
 * 登录本身能成、但页面接口一直 401/403（账号没开通、站点规则变了）时，没有这道闸会一直退出、重登、重开。
 * 和桌面端 `rememberDesktopAuthExpiry` 同一个规矩：重登后仍失效就停下，交给用户自己再点。
 */
internal class AutoReopenGuard(
    private val windowMs: Long = WINDOW_MS,
    private val duplicateMs: Long = DUPLICATE_MS,
) {
    enum class Decision {
        /** 自动重开这一页。 */
        REOPEN,
        /** 刚批过重开：同一页几个请求先后报失效，算同一次，不重开也不提示。 */
        DUPLICATE,
        /** 时间窗里已经重开过一次还失效：停下，提示用户。 */
        GIVE_UP,
    }

    private val lastReopenAt = HashMap<String, Long>()

    /** [key] 这一页现在该怎么办；批了重开就记下这次的时刻。被拦下的那次不记，时间窗从上次重开算起。 */
    @Synchronized
    fun decide(key: String, now: Long): Decision {
        val last = lastReopenAt[key]
        val elapsed = last?.let { now - it }
        return when {
            // 没记过，或时钟往回拨了：照常重开
            elapsed == null || elapsed < 0 || elapsed > windowMs -> {
                lastReopenAt[key] = now
                Decision.REOPEN
            }
            elapsed <= duplicateMs -> Decision.DUPLICATE
            else -> Decision.GIVE_UP
        }
    }

    companion object {
        /** 与桌面端 `AUTH_RETRY_WINDOW_MS` 同值。 */
        const val WINDOW_MS = 30_000L

        /** 重开要等退场动画、再重登，这么短的间隔里不可能已经重开过又失效，只会是同一次失效的其它请求。 */
        const val DUPLICATE_MS = 2_000L
    }
}
