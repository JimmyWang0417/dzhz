package com.xjtu.toolbox.home

import com.xjtu.toolbox.auth.AccountType
import com.xjtu.toolbox.nav.AppRoute
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.datetime.LocalDateTime

class ServiceSearchTest {
    @Test
    fun quickChipsFollowHostCapabilities() {
        assertEquals(listOf("课表", "空教室", "校园卡", "成绩", "付款码", "通知"), GlobalSearchIndex.quickChips(null))
        val routes = setOf(AppRoute.JwappScore.id, AppRoute.Schedule.id)
        assertEquals(listOf("课表", "成绩"), GlobalSearchIndex.quickChips(routes))
        assertTrue(GlobalSearchIndex.search("付款码", openable = routes).isEmpty())
        assertTrue(GlobalSearchIndex.entries(openable = emptySet()).isEmpty())
    }

    @Test
    fun matchesAliasesFeaturesAndNonHomeServices() {
        val routes = setOf(AppRoute.JwappScore.id, AppRoute.CampusCard.id, AppRoute.Settings.id)
        fun routeOf(query: String) = GlobalSearchIndex.search(query, openable = routes)
            .filterIsInstance<SearchEntry.Screen>().single().route
        assertEquals(AppRoute.JwappScore, routeOf("  GpA  "))
        assertEquals(AppRoute.CampusCard, routeOf("干饭人账单"))
        assertEquals(AppRoute.Settings, routeOf("偏好"))
        assertTrue(GlobalSearchIndex.search("问小岱", openable = routes).isEmpty())
    }

    @Test
    fun pinyinUsesTheSameVisibilityFilterAsChineseSearch() {
        val routes = setOf(AppRoute.CampusCard.id)
        for (query in listOf("校园卡", "xiaoyuanka", "xyk")) {
            val result = GlobalSearchIndex.search(query, openable = routes)
            assertEquals(AppRoute.CampusCard, (result.single() as SearchEntry.Screen).route)
            assertTrue(GlobalSearchIndex.search(query, openable = emptySet()).isEmpty())
        }
    }

    @Test
    fun accountAndPluginServicesRetainTheirOwnVisibility() {
        val routes = setOf(AppRoute.Iclassface.id)
        assertTrue(GlobalSearchIndex.entries(AccountType.POSTGRADUATE, openable = routes).isEmpty())
        assertEquals(1, GlobalSearchIndex.entries(AccountType.UNDERGRADUATE, openable = routes).size)
        val plugin = AppService(AppRoute.Plugin("test"), "测试插件", "", ServiceCategory.TOOL, pluginPage = true)
        val hit = GlobalSearchIndex.search("测试插件", extra = listOf(plugin)).single()
        assertEquals(plugin.route, (hit as SearchEntry.Screen).route)
        assertTrue(GlobalSearchIndex.search("测试插件", extra = listOf(plugin), openable = routes).isEmpty())
    }

    @Test
    fun spokenWordsFindTheFeature() {
        fun first(query: String) = (GlobalSearchIndex.search(query).first() as SearchEntry.Screen).route
        val spoken = mapOf(
            "学生卡" to AppRoute.CampusCard, "挂科" to AppRoute.JwappScore, "没课" to AppRoute.EmptyRoom,
            "共享教室" to AppRoute.EmptyRoom, "占座" to AppRoute.Library, "逃课" to AppRoute.Attendance,
            "什么时候放假" to AppRoute.SchoolCalendar, "我要请假" to AppRoute.Attendance, "怎么去创新港" to AppRoute.CampusBus,
        )
        for ((query, route) in spoken) assertEquals(route, first(query), query)
        // 目录里搜得到的排在前面、顺序不变；两个字母不猜
        assertEquals("空闲教室", GlobalSearchIndex.search("空闲教室").first().title)
        assertTrue(GlobalSearchIndex.search("at").none { it is SearchEntry.Screen })
        // 这一端打不开的不出
        assertTrue(GlobalSearchIndex.search("挂科", openable = setOf(AppRoute.CampusCard.id)).isEmpty())
    }

    private class Home(
        override val stats: Map<String, HomeStat> = emptyMap(),
        override val weekNumber: Int = 0,
        override val nextUp: HomeNextUp? = null,
    ) : HomeHost {
        override val audience = AccountType.UNDERGRADUATE
        override val honoredCards = emptySet<HomeCard>()
        override val greetingName = ""
        override val dateLabel = ""
    }

    @Test
    fun answersAppearOnlyWithData() {
        val now = LocalDateTime(2027, 1, 4, 7, 0)
        val queries = listOf("没钱了", "第几周", "下节课", "下场考试")
        // 「正在读取课表」这类占位没有开始时刻，不算答案；已经开始的也不算
        val waiting = HomeHero.placeholder(loaded = false, scheduleMissing = false)
        val begun = waiting.copy(title = "线性代数", startAt = now)
        for (next in listOf(null, waiting, begun)) for (query in queries) {
            assertTrue(searchAnswers(query, Home(nextUp = next), now).isEmpty(), query)
        }
        assertTrue(searchAnswers("余额", Home(stats = mapOf(AppRoute.CampusCard.id to HomeStat("待验证"))), now).isEmpty())
        val home = Home(
            stats = mapOf(AppRoute.CampusCard.id to HomeStat("¥32.10"), EXAM_KEY to HomeStat("高等数学", "还有 3 天", startAt = "2027-01-07T09:00")),
            weekNumber = 17,
            nextUp = waiting.copy(title = "线性代数", startAt = LocalDateTime(2027, 1, 4, 8, 0)),
        )
        val answers = queries.map { searchAnswers(it, home, now).single() }
        assertEquals(listOf(AppRoute.CampusCard, AppRoute.SchoolCalendar, AppRoute.Schedule, AppRoute.Schedule), answers.map { it.route })
        assertEquals("¥32.10", answers[0].value)
        assertEquals("线性代数", answers[2].title)
        assertEquals("高等数学", answers[3].title)
        // 当天、近几天有好几场、三天以后，都要看得到几点
        for ((day, label) in listOf("2027-01-04" to "今天考试", "2027-01-04" to "近 7 天 3 场", "2027-01-08" to "还有 4 天")) {
            val exam = HomeStat("高等数学", "$label · 09:00 · 主楼A-101", startAt = "${day}T09:00")
            assertTrue("09:00" in searchAnswers("考试", Home(stats = mapOf(EXAM_KEY to exam)), now).single().note, label)
        }
    }

    @Test
    fun recognizesAddressesWithoutRewritingThePathOrQuery() {
        assertEquals("https://Example.COM/Course?ID=1", searchUrlOf(" Example.COM/Course?ID=1 "))
        assertEquals("HTTPS://localhost:8080", searchUrlOf("HTTPS://localhost:8080"))
        assertNull(searchUrlOf("成绩 查询"))
        assertNull(searchUrlOf("file:///test"))
    }
}
