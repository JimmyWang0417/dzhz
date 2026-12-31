package com.xjtu.toolbox.officialservices

import com.xjtu.toolbox.util.searchRanked
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.IOException

class OfficialServicesParseTest {

    private val raw = """
        {"code":0,"message":null,"data":[
          {"label":"教育教学","services":[
            {"id":"a1","serviceName":"本科生在读证明（异地护照申请）","serviceUrl":"https://workflow.xjtu.edu.cn/fe/taskCenter/one/application?app_id=278",
             "iconUrl":"https://ywtb.xjtu.edu.cn/portal-minio/service/1.png","serviceDepartmentName":"教务处","serviceSource":"教务处",
             "serviceDesc":"本流程仅适用于异地户籍申请护照。","contactInformation":"82666406/82668305",
             "servicePinYin":"benkeshengzaiduzhengming","clickNum":14994,"aggregationServices":{"aggregationServiceList":[]}},
            {"id":"a2","serviceName":"空入口","serviceUrl":null,"aggregationServices":{"aggregationServiceList":[]}}
          ]},
          {"label":"校园生活","services":[
            {"id":"z1","serviceName":"体检专区","serviceUrl":null,"servicePicUrl":"https://ywtb.xjtu.edu.cn/portal-minio/service/z.png",
             "serviceSource":"校医院","clickNum":null,"aggregationServices":{"aggregationServiceList":[
               {"id":"c1","serviceId":"s1","service_name":"体检预约","service_url":"https://health.xjtu.edu.cn/homePage/index1","service_icon":"https://ywtb.xjtu.edu.cn/portal-minio/service/c.png","needLocalNetWork":true},
               {"id":"c2","serviceId":"s2","service_name":"检验报告查询","service_url":" https://org.xjtu.edu.cn/openplatform/oauth/authorize?appId=1615 "},
               {"id":"c3","serviceId":"s3","service_name":"重复","service_url":"https://health.xjtu.edu.cn/homePage/index1"},
               {"id":"c4","serviceId":"s4","service_name":"体检预约","service_url":"https://health.xjtu.edu.cn/homePage/index1","needLocalNetWork":true},
               {"id":"c5","serviceId":"s5","service_name":"体检预约","service_url":"https://health.xjtu.edu.cn/homePage/index1","needLocalNetWork":false}
             ]}}
          ]},
          {"label":"空分类","services":[]}
        ]}
    """.trimIndent()

    @Test fun parsesCategoriesServicesAndZones() {
        val categories = OfficialServicesQuery.parse(raw)
        assertEquals(listOf("教育教学", "校园生活"), categories.map { it.name })

        val cert = categories[0].services.single()
        assertEquals("本科生在读证明（异地护照申请）", cert.name)
        assertEquals("教务处", cert.department)
        assertEquals(14994, cert.clicks)
        assertFalse(cert.isZone)

        val zone = categories[1].services.single()
        assertTrue(zone.isZone)
        assertEquals("", zone.url)
        assertEquals("校医院", zone.department)
        assertEquals("https://ywtb.xjtu.edu.cn/portal-minio/service/z.png", zone.icon)
        // 地址去首尾空白；名称、地址、访问方式都相同的才算重复（c4 去掉），共用地址但名称或校内标记不同的留着（c3）
        // c5 与 c1 名称、地址都相同，只有访问方式不同：也要留着
        assertEquals(listOf("体检预约", "检验报告查询", "重复", "体检预约"), zone.children.map { it.name })
        assertEquals(
            listOf(
                "https://health.xjtu.edu.cn/homePage/index1",
                "https://org.xjtu.edu.cn/openplatform/oauth/authorize?appId=1615",
                "https://health.xjtu.edu.cn/homePage/index1",
                "https://health.xjtu.edu.cn/homePage/index1",
            ),
            zone.children.map { it.url },
        )
        assertFalse(zone.children[2].campusOnly)
        assertEquals(listOf(true, false), listOf(zone.children[0].campusOnly, zone.children[3].campusOnly))
        assertNull(zone.children[1].icon)
        // 学校标的「校内」：校外要经 WebVPN
        assertTrue(zone.children[0].campusOnly)
        assertFalse(zone.children[1].campusOnly)
        assertFalse(cert.campusOnly)
    }

    @Test fun searchMatchesNamePinyinAndDepartment() {
        val cert = OfficialServicesQuery.parse(raw)[0].services.single()
        fun hits(q: String) = listOf(cert).searchRanked(q, OfficialServiceEntry::searchFields).isNotEmpty()
        assertTrue(hits("在读证明"))
        assertTrue(hits("zaidu zheng"))
        assertTrue(hits("zdzm"))
        assertTrue(hits("教务"))
        assertFalse(hits("网费"))
    }

    @Test fun flagsEntriesTheBuiltInBrowserCannotOpen() {
        // 单测里没有 Android 的网络安全配置：按 network_security_config.xml 的口径注入一份（学校域名 + 白名单内网地址）
        val allowed = setOf("202.117.17.144")
        val cleartext = { host: String -> host == "xjtu.edu.cn" || host.endsWith(".xjtu.edu.cn") || host in allowed }
        fun issue(url: String) = officialServiceOpenIssue(url, cleartext)
        // 微信小程序桥（交大公益 / 思源悦捐）
        assertTrue(issue("https://ywtb.xjtu.edu.cn/dataService/H5/wechart/index.html?username=wx51f3fbe0a716b6d0&path=pages/index")!!.contains("微信"))
        // 开放平台授权后落到不许明文的地址（一卡通手持签到）
        assertTrue(issue("https://org.xjtu.edu.cn/openplatform/oauth/authorize?responseType=code&scope=user_info&appId=1609&state=1234&redirectUri=http%3A%2F%2F49.208.37.92%3A8077%2FlightappService%2Fhost")!!.contains("http"))
        // 许明文的落地照常打开（学生公寓、体育场馆、图书馆主页）
        assertNull(issue("https://org.xjtu.edu.cn/openplatform/oauth/authorize?appId=1445&redirectUri=http%3A%2F%2Fhousing2021.xjtu.edu.cn%2Fappsys%2FxjtuCASLogin%2FmobileLogin"))
        assertNull(issue("https://org.xjtu.edu.cn/openplatform/oauth/authorize?appId=1659&redirectUri=http%3A%2F%2F202.117.17.144%3A8080%2Fweb%2Fcas%2Foauth2url.html"))
        assertNull(issue("http://www.lib.xjtu.edu.cn/"))
        // redirect_uri 是 base64 串、解析不出地址时按入口本身判；https 入口不问明文策略
        assertNull(issue("https://org.xjtu.edu.cn/openplatform/oauth/authorizesw?redirect_uri=base64aHR0cHM6Ly9zcy54anR1LmVkdS5jbg=="))
        assertNull(officialServiceOpenIssue("https://workflow.xjtu.edu.cn/fe/taskCenter/one/application?app_id=278") { error("https 不该问明文策略") })
    }

    @Test fun accountSnapshotDetectsHalfwaySwitch() {
        val a = com.xjtu.toolbox.account.AccountContext.suffixFor("A")
        val b = com.xjtu.toolbox.account.AccountContext.suffixFor("B")
        // 稳定：会话命名空间与激活账号一致
        assertTrue(OfficialServicesAccountSnapshot(1, "A", a).settled)
        // 切号进行到一半：代数已加、会话已换成 B，激活账号还是 A
        assertFalse(OfficialServicesAccountSnapshot(2, "A", b).settled)
        // 开头与结尾的快照不同（代数变了 / 账号变了）就作废这轮结果
        assertTrue(OfficialServicesAccountSnapshot(1, "A", a) != OfficialServicesAccountSnapshot(2, "A", a))
        assertTrue(OfficialServicesAccountSnapshot(1, "A", a) != OfficialServicesAccountSnapshot(1, "B", b))
        assertEquals(OfficialServicesAccountSnapshot(1, "A", a), OfficialServicesAccountSnapshot(1, "A", a))
    }

    @Test(expected = IOException::class) fun serverErrorIsThrown() {
        OfficialServicesQuery.parse("""{"code":-1,"message":"服务异常","data":null}""")
    }
}
