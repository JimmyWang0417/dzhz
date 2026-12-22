package com.xjtu.toolbox.sports

import com.xjtu.toolbox.fitness.FitnessScore
import com.xjtu.toolbox.fitness.FitnessYear
import com.xjtu.toolbox.home.HomeStat
import com.xjtu.toolbox.nav.AppRoute
import com.xjtu.toolbox.schedule.ScheduleCacheStore
import kotlin.test.*

class MobileFitnessPageTest {
    private val cache = object : ScheduleCacheStore {
        private val rows = mutableMapOf<String, String>()
        override fun readJson(key: String, ttlMs: Long) = rows[key]
        override fun readJsonStale(key: String) = rows[key]
        override fun writeJson(key: String, json: String) { rows[key] = json }
        override fun dropJson(key: String) { rows.remove(key) }
        override fun ageMsOfJson(key: String): Long? = null
    }

    @Test fun previousVisitCannotPublishOrOpenLinks() {
        var epoch = 4L
        val opened = mutableListOf<AppRoute>()
        val published = mutableListOf<HomeStat>()
        val page = MobileFitnessPage("student", epoch, cache, { fail() }, { epoch == 4L }, { opened.add(it) }) {
            published.add(it)
        }
        val year = FitnessYear("2026", "2026 学年", true)
        val score = FitnessScore("", "", "83", "良好", "", "", "", "", emptyList())
        assertEquals("student_4", page.accountKey)
        page.scoreLoaded(year, score)
        page.openWeb("https://example.org")
        epoch++
        page.scoreLoaded(year, score.copy(totalScore = "90"))
        page.openWeb("https://example.org/old")
        assertEquals(listOf(HomeStat("83", "2026 学年 · 良好")), published)
        assertEquals(listOf<AppRoute>(AppRoute.Browser("https://example.org")), opened)
    }
}
