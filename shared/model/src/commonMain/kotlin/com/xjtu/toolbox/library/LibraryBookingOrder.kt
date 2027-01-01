package com.xjtu.toolbox.library

/** 「我的预约」有好几处在查：图书馆页、首页、提醒。回来的先后不等于发出的先后，晚到的旧结果要整份丢掉。 */
object LibraryBookingOrder {
    /**
     * [askedAt] 发出的查询现在还作不作数：之后已经有更晚的结果记下（[acceptedAt]），
     * 或者用户又约座、签到、离开过（[actedAt]），就不作数。
     * 记下的时刻比现在还晚，说明手机的时间往回调过，不拿它比。
     */
    fun accepts(askedAt: Long, acceptedAt: Long, actedAt: Long, now: Long): Boolean =
        listOf(acceptedAt, actedAt).none { it in (askedAt + 1)..now }
}
