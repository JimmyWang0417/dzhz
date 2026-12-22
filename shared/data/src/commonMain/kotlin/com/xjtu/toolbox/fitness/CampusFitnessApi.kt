package com.xjtu.toolbox.fitness

import kotlinx.serialization.json.*
import com.xjtu.toolbox.html.dom.HtmlDom
import io.ktor.http.Url

/** Verified against the public notice, item and graduation pages; no local score estimates. */
internal class CampusFitnessApi(private val transport: CampusSportsTransport) {
    suspend fun modules(): List<SportsFitnessModule> =
        transport.read(FitnessEndpoint.MODULES, "module_id" to "141").sportsList().map {
            SportsFitnessModule(it.sportsText("module_id"), it.sportsText("module_name"),
                it.sportsText("module_url"), sportsPlainText(it.sportsText("msg")))
        }

    suspend fun notices(page: Int): List<SportsFitnessRecord> =
        transport.read(FitnessEndpoint.NOTICES, "page" to page.toString(), "notice_type" to "1", "type" to "1")
            .sportsList().map { SportsFitnessRecord(it.sportsText("id"), sportsPlainText(it.sportsText("title")), it.sportsText("create_time")) }

    suspend fun notice(id: String): SportsFitnessDocument {
        require(id.isNotBlank())
        val data = transport.read(FitnessEndpoint.NOTICE, "id" to id).sportsObject()
        val content = data.sportsText("content")
        val page = Url("${FitnessWire.ORIGIN}/bdlp_h5_fitness_test/view/main/notice/notice-detail.html")
        val links = if (data.sportsText("content_type") == "2" || data.sportsText("content_preview") == "1") {
            listOfNotNull(resolveFitnessLink(page, content)?.toString())
        } else {
            val html = HtmlDom.parseDocument(content)
            val base = html.selectFirst("base")?.attr("href")?.let { resolveFitnessLink(page, it) } ?: page
            html.elements().mapNotNull { element ->
                when (element.tag) {
                    "a" -> resolveFitnessLink(base, element.attr("href"))?.toString()
                    "img" -> resolveFitnessLink(base, element.attr("src"))?.toString()
                    else -> null
                }
            }.distinct().toList()
        }
        return SportsFitnessDocument(
            SportsInformation(data.sportsText("title"), listOf(
                SportsField("发布时间", data.sportsText("create_time")),
                SportsField("正文", sportsPlainText(content)),
            )), links,
        )
    }

    suspend fun graduation(): SportsInformation {
        // This endpoint uses result/msg, unlike the usual status/info envelope.
        val root = transport.read(FitnessEndpoint.GRADUATION).sportsObject()
        // 未到毕业学年时学校给 result=false 或空 data，原样展示学校说明
        val data = (root["data"] as? JsonObject)?.takeIf { it.isNotEmpty() }
        if (root.sportsText("result") !in setOf("1", "true") || data == null)
            throw CampusSportsFailure(root.sportsText("msg").ifBlank { "学校暂未返回毕业分数" })
        val defs = listOf("scoreTotal" to "毕业分数", "scoreGrade" to "毕业等级") +
            if (data.sportsText("allScore") in setOf("1", "true")) listOf(
                "score1" to "大一分数", "score2" to "大二分数", "score3" to "大三分数", "score4" to "大四分数",
            ) else emptyList()
        return SportsInformation("毕业分数", sportsFields(data, defs))
    }

    suspend fun qrCode(): String {
        val data = transport.read(FitnessEndpoint.USER_INFO).sportsObject()
        // pages_mine/ewm renders studentNum, rather than qrcode_info.
        return data.sportsText("number").ifBlank { data.sportsText("student_num") }
            .ifBlank { throw CampusSportsFailure("学校暂未返回学号，无法生成体测二维码。") }
    }

    suspend fun item(year: String, item: Int): SportsInformation {
        require(year.isNotBlank() && item in 1..7)
        val data = transport.read(FitnessEndpoint.ITEM_DETAILS, "item_num" to item.toString(), "year_num" to year).sportsObject()
        val info = data["info"]?.sportsObject()
        val fields = info?.let { sportsFields(it, listOf("value_1" to "成绩", "value_2" to "体重", "grade" to "等级")) }.orEmpty()
        val history = (data["list"] as? JsonArray).orEmpty().map { element ->
            val row = element.sportsObject()
            SportsField(row.sportsText("exam_time"), listOf(row.sportsText("value_1"), row.sportsText("value_2")).filter(String::isNotBlank).joinToString(" / "))
        }
        return SportsInformation(FITNESS_ITEM_DEFS[item - 1].second, fields + history)
    }
}
