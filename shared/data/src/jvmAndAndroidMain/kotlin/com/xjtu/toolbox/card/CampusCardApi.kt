// l10n-ignore-file
package com.xjtu.toolbox.card

import com.xjtu.toolbox.auth.SiteSession
import okhttp3.Request
import com.xjtu.toolbox.util.todayOnCampus
import kotlinx.datetime.DateTimeUnit
import kotlinx.datetime.LocalDate
import kotlinx.datetime.minus

class CampusCardApi(site: SiteSession) {
    internal val core = CampusCardApiCore { url ->
        val body = site.executeWithReAuth(Request.Builder().url(url).get().build()).use {
            it.body?.string() ?: throw RuntimeException("空响应")
        }
        val token = site.localToken
        CampusCardReply(body, token["card_account"].orEmpty(), token["user_name"].orEmpty(), token["student_no"].orEmpty())
    }

    suspend fun getCardInfo(): CardInfo = core.getCardInfo()

    suspend fun getTransactions(
        // 日期参数是 kotlinx-datetime 的（:core 的屏与端口都用它）；默认值按学校时区的今天
        // （[todayOnCampus]，不跟运行机器的时区走），减三个月是日历减法。
        startDate: LocalDate = todayOnCampus().minus(3, DateTimeUnit.MONTH),
        endDate: LocalDate = todayOnCampus(),
        page: Int = 1,
        pageSize: Int = 30
    ): Pair<Int, List<Transaction>> = core.getTransactions(startDate, endDate, page, pageSize)
}
