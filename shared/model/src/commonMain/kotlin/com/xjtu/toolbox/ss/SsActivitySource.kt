package com.xjtu.toolbox.ss

/** 活动列表的排法。 */
enum class SsActivityOrder { TIME, HOT, POINTS }

/** 智慧社区活动的取数接口。页面在 `:feature:campus`，实现是 `:shared:data` 的 `SsActivityApi`，会话由各端给。 */
interface SsActivitySource {
    /** 活动列表。[keyword] 按名称搜。取不满一页就是到底了。 */
    suspend fun list(
        keyword: String = "", order: SsActivityOrder = SsActivityOrder.TIME, page: Int = 1, pageSize: Int = 20,
    ): List<SsActivity>

    /** 能开集体活动证明的候选：未结束的讲座类活动，一次给全。 */
    suspend fun groupProofCandidates(perWord: Int = 10): List<SsActivity>

    suspend fun detail(id: String): SsActivityDetail

    /** 一键报名。截止时间服务端保存时才查，调用方先看 [SsActivityDetail.applyBlocker]。 */
    suspend fun apply(id: String)

    suspend fun cancel(id: String)

    /** 现场签到 / 签退：输入现场给的 6 位验证码。需定位的活动由调用方先核对位置（[SsSignRange.withinSignRange]）。 */
    suspend fun signIn(id: String, code: String)

    suspend fun myApplies(page: Int = 1, pageSize: Int = 30): List<SsMyApply>

    /** 封面原图；取不到给 null。 */
    suspend fun image(url: String): ByteArray?

    /** 官方网页上这个活动的详情页：附件报名、团体报名在那里办。 */
    fun webUrl(id: String): String
}
