package com.xjtu.toolbox.faculty

import io.ktor.http.Url
import java.util.concurrent.ConcurrentLinkedQueue
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertIs
import kotlin.test.assertTrue
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.runBlocking

class FacultyDirectSourceTest {
    private val site = "https://gr.xjtu.edu.cn/example"
    private val home = "$site/zh_CN/index.htm"
    private val english = "$site/en/index.htm"
    private val intro = "$site/zh_CN/zdylm/2/list/index.htm"
    private val research = "$site/zh_CN/yjgk/3/list/index.htm"
    private val papers = "$site/zh_CN/lwcg/4/list/index.htm"

    @Test fun publicPhotoUpgradesOnlyKnownSchoolHosts() {
        assertEquals("https://gr.xjtu.edu.cn/p.jpg", FacultyDirectSource.absoluteUrl("HTTP://gr.xjtu.edu.cn:80/p.jpg"))
        assertEquals("https://faculty.xjtu.edu.cn/p.jpg", FacultyDirectSource.absoluteUrl("//faculty.xjtu.edu.cn/p.jpg"))
        assertEquals("", FacultyDirectSource.absoluteUrl("https://user@gr.xjtu.edu.cn/p.jpg"))
    }

    private fun member(url: String) = FacultyMember(teacherId = 1, name = "示例教师", homepageUrl = url)

    @Test
    fun `拆页后按 ID 补主页并在本地筛选`() = runBlocking {
        val urls = mutableListOf<Url>()
        val source = FacultyDirectSource(FacultyDirectTransport { request ->
            val url = Url(request.url)
            urls += url
            assertEquals("faculty.xjtu.edu.cn", url.host)
            assertEquals("/system/resource/tsites/advancesearch.jsp", url.encodedPath)
            assertEquals("示例 + &", url.parameters["teacherName"])
            assertEquals("", url.parameters["tutorType"])
            assertEquals("0", url.parameters["rankid"])
            assertEquals("false", url.parameters["ispreview"])
            assertEquals("https://faculty.xjtu.edu.cn/search.jsp", request.headers["Referer"])
            val body = when {
                url.parameters["showlang"] == "en" -> {
                    assertEquals("1", url.parameters["profilelen"])
                    """{"teacherData":[{"teacherId":2,"url":"$site/en/index.htm"}]}"""
                }
                url.parameters["pagesize"] == "2" -> "{}"
                url.parameters["pageindex"] == "1" -> {
                    """{"totalnum":2,"teacherData":[{"teacherId":1,"url":"$home","prorank":"副教授","doctorTutor":1}]}"""
                }
                else -> """{"totalnum":2,"teacherData":[{"teacherId":2,"prorank":"教授","doctorTutor":"1"}]}"""
            }
            FacultyDirectResponse(200, body)
        })
        val query = FacultySearchQuery(
            name = "  示例 + &  ",
            tutorOnly = FacultySearchQuery.TutorFilter.DOCTORAL,
            proRank = "教授",
        )
        val page = source.search(query, pageSize = 2)
        assertEquals(2, page.total)
        assertEquals(listOf(2L), page.members.map { it.teacherId })
        assertEquals(home, page.members.single().homepageUrl)
        assertEquals(listOf("zh_CN", "zh_CN", "zh_CN", "en"), urls.map { it.parameters["showlang"] })
        assertEquals(listOf("1", "1", "2", "1"), urls.map { it.parameters["pageindex"] })
        assertEquals(listOf("2", "1", "1", "2"), urls.map { it.parameters["pagesize"] })
    }

    @Test
    fun `只在规整检索结果时可选解包主页地址`() = runBlocking {
        val wrapped = "https://wrapped.example/synthetic"
        val transport = FacultyDirectTransport {
            FacultyDirectResponse(200, """{"teacherData":[{"teacherId":1,"url":"$wrapped"}]}""")
        }
        val source = FacultyDirectSource(transport) {
            assertEquals(wrapped, it)
            "http://gr.xjtu.edu.cn/en/web/Example Site/home"
        }
        val canonical = "https://gr.xjtu.edu.cn/Example%20Site/zh_CN/index.htm"
        assertEquals(canonical, source.search().members.single().homepageUrl)
        assertEquals("Example Site", FacultyUrls.siteOf(canonical))
        val direct = FacultyDirectSource(transport)
        assertEquals(wrapped, direct.search().members.single().homepageUrl)
        assertEquals(HomepageResult.External(wrapped), direct.homepage(member(wrapped)))
    }

    @Test
    fun `筛选优先节点自身文本并按 id 去重`() = runBlocking {
        val source = FacultyDirectSource(FacultyDirectTransport { request ->
            assertEquals("https://faculty.xjtu.edu.cn/search.jsp?urltype=tree.TreeTempUrl&wbtreeid=1041", request.url)
            assertEquals("https://faculty.xjtu.edu.cn/index.jsp", request.headers["Referer"])
            FacultyDirectResponse(200, """
                <ul>
                  <li onclick="selectByCollege(this,1)"><span>|--</span>学院甲</li>
                  <li onclick="selectByCollege(this,1)">|--重复</li>
                  <li onclick="selectByDiscipline(this,2)"><span>|--</span><b>学科甲</b></li>
                  <li onclick="selectByEnrollDiscipline(this,3)">|-- 招生学科甲</li>
                  <li onclick="selectByHonor(this,4)">|--|--荣誉甲</li>
                </ul>
            """.trimIndent())
        })
        assertEquals(
            FacultyFilters(
                colleges = listOf(FacultyOption(1, "学院甲", 0)),
                disciplines = listOf(FacultyOption(2, "学科甲", 2)),
                enrollDisciplines = listOf(FacultyOption(3, "招生学科甲", 2)),
                honors = listOf(FacultyOption(4, "荣誉甲", 4)),
            ),
            source.filters(),
        )
    }

    @Test
    fun `主页解析字段和栏目树且只对入选栏目附带原页 Referer`() = runBlocking {
        val requests = ConcurrentLinkedQueue<FacultyDirectRequest>()
        val source: FacultySource = FacultyDirectSource(FacultyDirectTransport { request ->
            requests.add(request)
            when (request.url) {
                home -> FacultyDirectResponse(200, """
                    <html><head><title>示例&nbsp;教师 西安交通大学教师主页</title></head>
                    <body>
                      <div class="jszy_cn07"><p>职称：教授</p><p>电子邮箱：${"a".repeat(40)}</p><p>学科：示例学科</p></div>
                      <nav><ul><li><a href="/example/zh_CN/zhym/1/list/index.htm">基本信息</a>
                        <ul><li><a href="$intro">基本信息</a></li></ul></li>
                        <li><a href="$research">研究领域</a></li>
                        <li><a href="$papers">论文</a></li>
                        <li><a href="https://outside.example/other/zh_CN/zdylm/9/list/index.htm">个人简介</a></li>
                      </ul></nav>
                      <script><a href="/example/zh_CN/lwcg/8/list/index.htm">不应解析</a></script>
                    </body></html>
                """.trimIndent())
                intro -> FacultyDirectResponse(200, """<div class="subs"><p>示例简介</p></div>""")
                research -> FacultyDirectResponse(404, "")
                papers -> FacultyDirectResponse(200, "<p>共&nbsp;0 条</p>")
                else -> error("未定义的合成请求")
            }
        })

        val profile = assertIs<HomepageResult.Success>(source.homepage(member(home))).profile
        assertEquals("cn07", profile.template)
        assertEquals("示例 教师", profile.titleName)
        assertEquals(mapOf("职称" to "教授", "学科" to "示例学科"), profile.fields)
        assertEquals(listOf(1L, 2L, 3L, 4L), profile.columns.map { it.columnId })
        assertEquals(listOf(null, 1L, null, null), profile.columns.map { it.parentId })
        assertEquals(listOf(0, 1, 0, 0), profile.columns.map { it.depth })
        assertEquals(listOf(FacultySection(SectionKind.INTRO, "个人简介", intro, listOf("示例简介"))), profile.sections)
        assertEquals(mapOf(4L to 0), profile.itemCounts)
        assertEquals(listOf(3L), profile.moreColumns().map { it.columnId })
        assertEquals(setOf(home, intro, research, papers), requests.map { it.url }.toSet())
        assertEquals(4, requests.size)
        requests.forEach {
            assertEquals(setOf("User-Agent", "Accept-Language", "Referer"), it.headers.keys)
            assertTrue(it.headers.getValue("User-Agent").contains("Chrome/120.0.0.0"))
            assertEquals("zh-CN,zh;q=0.9,en;q=0.6", it.headers["Accept-Language"])
            assertEquals(if (it.url == home) "https://faculty.xjtu.edu.cn/search.jsp" else home, it.headers["Referer"])
        }
    }

    @Test
    fun `只对公开标准主页发请求并保留英文降级`() = runBlocking {
        val requests = mutableListOf<FacultyDirectRequest>()
        val source = FacultyDirectSource(FacultyDirectTransport { request ->
            requests += request
            FacultyDirectResponse(200, if (request.url == english) "<title>Example</title>" else "<title>error</title>")
        })
        val externalUrls = listOf(
            "https://outside.example/zh_CN/index.htm",
            "https://gr.xjtu.edu.cn.outside.example/example/zh_CN/index.htm",
            "$home/",
            "$home?extra=test",
            "$home#fragment",
            english,
            "https://gr.xjtu.edu.cn/a%2Fb/zh_CN/index.htm",
            "http://gr.xjtu.edu.cn/example/zh_CN/index.htm",
            "https://gr.xjtu.edu.cn/%ZZ/zh_CN/index.htm",
            "https://gr.xjtu.edu.cn:8443/example/zh_CN/index.htm",
            "https://gr.xjtu.edu.cn:bad/example/zh_CN/index.htm",
        )
        assertEquals(HomepageResult.Unavailable, source.homepage(member("")))
        externalUrls.forEach { assertEquals(HomepageResult.External(it), source.homepage(member(it))) }
        assertTrue(requests.isEmpty())
        assertEquals(HomepageResult.External(english), source.homepage(member(home)))
        assertEquals(listOf(home, english), requests.map { it.url })
        assertEquals(null, requests.last().headers["Referer"])
    }

    @Test
    fun `主页英文降级保留协程取消`() {
        val source = FacultyDirectSource(FacultyDirectTransport { request ->
            if (request.url == english) throw CancellationException("synthetic cancellation")
            FacultyDirectResponse(200, "<title>error</title>")
        })
        assertFailsWith<CancellationException> { runBlocking { source.homepage(member(home)) } }
    }
}
