// l10n-ignore-file
package com.xjtu.toolbox.iclassface

import com.xjtu.toolbox.auth.read
import com.xjtu.toolbox.auth.SiteChannel
import com.xjtu.toolbox.auth.*
import com.xjtu.toolbox.html.dom.HtmlDom
import com.xjtu.toolbox.util.todayOnCampus
import kotlinx.datetime.LocalDate

/**
 * 人脸识别签到查询 API（iclassface.xjtu.edu.cn）
 *
 * 只做「今天刷没刷上卡」这一件事：POST /checkin/records 提交日期，解析返回的
 * 服务端渲染 HTML 表格。不涉及 /wifi/location（教室定位，依赖真实校园网 WiFi
 * 环境，客户端无法稳定复刻，详见 PLAN.md）。
 */
class IclassfaceApi(private val site: SiteChannel) {
    suspend fun fetchRecords(date: LocalDate = todayOnCampus()): List<CheckinRecord> {
        val url = IclassfaceLogin.CHECKIN_URL
        val request = CasRequest(url, mapOf("Referer" to url), listOf("date" to date.toString()))
        val reply = site.read(request)
        val code = reply.code
        val html = reply.text
        if (XJTULogin.isAuthFailureResponse(html)) throw SessionExpiredException(LoginType.ICLASSFACE.label)
        // 出错页里没有表格，解析出来是空的：不说清楚就成了「今天还没有签到」
        if (code !in 200..299) throw RuntimeException("考勤流水查询失败: HTTP $code")

        // 浏览器和 Jsoup 会为直接放在 table 下的 tr 补 tbody。共享 DOM 保留原始层级。
        return HtmlDom.parseBody(html).elements().filter { row ->
            row.tag == "tr" && (row.parent?.tag == "table" ||
                (row.parent?.tag == "tbody" && row.parent?.parent?.tag == "table"))
        }.mapNotNull { row ->
            val cells = row.children().filter { it.tag == "td" }
            if (cells.size < 6) return@mapNotNull null
            CheckinRecord(
                name = cells[1].text(),
                studentNo = cells[2].text(),
                time = cells[3].text(),
                location = cells[4].text(),
                type = cells[5].text(),
            )
        }.toList()
    }
}
