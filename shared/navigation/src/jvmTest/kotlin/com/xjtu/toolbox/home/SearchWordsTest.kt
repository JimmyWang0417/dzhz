package com.xjtu.toolbox.home

import com.xjtu.toolbox.home.SearchWords.Answer
import com.xjtu.toolbox.l10n.ResolvedLanguage
import com.xjtu.toolbox.nav.AppRoute
import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject

class SearchWordsTest {
    @Test fun embeddedWordsMatchTheSourceFiles() {
        val sources = File("search-words").listFiles()!!.filter { it.extension == "json" }
        val expected = sources.associate { it.nameWithoutExtension to Json.parseToJsonElement(it.readText()) }
        assertEquals(expected, Json.parseToJsonElement(SEARCH_WORDS_JSON).jsonObject.toMap())
    }

    @Test fun stopWordsAreNormalized() {
        for (word in SearchWords.stopWords) assertTrue(word.isNotBlank() && word == word.trim().foldWidth(), word)
    }

    @Test fun everyKeywordReachesItsServiceFirst() {
        val routes = AppServices.allFor(ResolvedLanguage.ZH_CN).associate { it.title to it.route.id }
        for ((title, words) in SearchWords.serviceKeywords) for (word in words) {
            assertEquals(routes.getValue(title), SearchWords.routesFor(word, loose = true).firstOrNull(), word)
        }
    }

    @Test fun looseMatchingFindsTheLongestWordInASentence() {
        assertEquals(AppRoute.JwappScore.id, SearchWords.routesFor("我想查一下挂科", loose = true).first())
        assertEquals(emptyList(), SearchWords.routesFor("我想查一下挂科", loose = false))
        // 「成绩单」比「成绩」长，只认长的
        assertEquals(listOf(AppRoute.Transcript.id), SearchWords.routesFor("哪里能打印成绩单", loose = true))
        // 「今天」太宽泛，字母词要整词对上
        assertEquals(emptyList(), SearchWords.routesFor("今天吃火锅", loose = true))
        assertEquals(emptyList(), SearchWords.routesFor("maple", loose = true))
        // 本身带套话的词、全角空格
        assertEquals(AppRoute.CampusMap().id, SearchWords.routesFor("主楼怎么走", loose = true).first())
        assertEquals(AppRoute.EmptyRoom.id, SearchWords.routesFor("没　课", loose = true).first())
        assertTrue(AppRoute.CampusCard.id in SearchWords.routesFor("xueshengka", loose = true))
    }

    @Test fun subjectDropsHowItIsAsked() {
        val asked = mapOf("校医院的电话是多少" to "校医院", "请问东一楼在哪里？" to "东一楼", "去主楼怎么走" to "主楼", "主楼A-403在哪" to "主楼A-403", "电话" to "", "kb" to "", "gpa" to "")
        for ((query, subject) in asked) assertEquals(subject, SearchWords.subjectOf(query), query)
    }

    @Test fun answersFollowWhatIsAsked() {
        val asked = mapOf(
            Answer.balance to listOf("还剩多少钱", "没钱了", "还有多少米", "饭卡余额", "余额是多少", "没钱了~"),
            Answer.week to listOf("现在第几周？", "这是几周"),
            Answer.next to listOf("下节课", "下节课在哪", "今天还有课吗"),
            Answer.exam to listOf("什么时候考试", "下场考试", "期末考试", "考试是什么时候", "考试在哪", "考试几号"),
        )
        for ((answer, queries) in asked) for (query in queries) assertEquals(listOf(answer), SearchWords.answersFor(query), query)
        for (query in listOf("考试成绩", "校园卡", "花了多少钱", "没课", "还差多少学分", "上课视频", "电费余额", "四六级考试", "周一有课吗", "乐跑要跑多少米", "微信余额")) {
            assertEquals(emptyList(), SearchWords.answersFor(query), query)
        }
    }
}
