package com.xjtu.toolbox.officialservices

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.IOException

class OfficialServicesQueryTest {
    @Test fun directoryPostMatchesPortalContract() {
        assertEquals("https://ywtb.xjtu.edu.cn/portal-api/v1/service/list", OfficialServicesQuery.URL)
        assertEquals("{}", OfficialServicesQuery.BODY)
        assertEquals("application/json", OfficialServicesQuery.CONTENT_TYPE)
        val headers = mapOf(
            "Accept" to "application/json",
            "Origin" to "https://superapp.xjtu.edu.cn",
            "Referer" to "https://superapp.xjtu.edu.cn/",
            "x-terminal-info" to "h5",
        )
        assertEquals(headers, OfficialServicesQuery.headers())
        assertEquals(headers + ("x-user-name" to "fixture"), OfficialServicesQuery.headers("fixture"))
    }

    @Test fun parserPreservesZoneChildrenWithDistinctAccessModes() {
        val groups = OfficialServicesQuery.parse(
            """
            {"code":0,"data":[
                {"label":"目录","services":[
                    {"serviceName":"无入口","serviceUrl":" "},
                    {"serviceName":"专区","serviceSource":"部门","aggregationServices":{"aggregationServiceList":[
                        {"serviceId":"first","service_name":"报名","service_url":" https://example.test/signup ","needLocalNetWork":true},
                        {"serviceId":"duplicate","service_name":"报名","service_url":"https://example.test/signup","needLocalNetWork":true},
                        {"serviceId":"public","service_name":"报名","service_url":"https://example.test/signup"}
                    ]}}
                ]},
                {"label":"空分类","services":[]}
            ]}
            """.trimIndent(),
        )
        val zone = groups.single().services.single()
        assertTrue(zone.isZone)
        assertEquals(listOf("专区", "部门"), zone.searchFields)
        assertEquals(listOf("first", "public"), zone.children.map { it.id })
        assertEquals("https://example.test/signup", zone.children.first().url)
        assertFalse(zone.children.last().campusOnly)
    }

    @Test fun parserReturnsEmptyDirectoryAndThrowsOriginalServerMessage() {
        assertTrue(OfficialServicesQuery.parse("""{"code":0,"data":null}""").isEmpty())
        val error = runCatching {
            OfficialServicesQuery.parse("""{"code":-1,"message":"fixture error","data":null}""")
        }.exceptionOrNull()
        assertTrue(error is IOException)
        assertEquals("fixture error", error?.message)
    }

    @Test fun miniProgramHintRequiresADomainBoundary() {
        for (host in listOf("servicewechat.com", "A.ServiceWechat.com")) {
            assertNotNull(officialServiceOpenIssue("https://$host/page") { false })
        }
        for (host in listOf("notservicewechat.com", "servicewechat.com.example", "example.test")) {
            assertNull(officialServiceOpenIssue("https://$host/?to=servicewechat.com") { false })
        }
    }

    @Test fun linkRulesUseDecodedRedirectAndKeepQueryKeyPrecedence() {
        val entry = "https://example.test/authorize"
        val denyCleartext: (String) -> Boolean = { false }
        assertNotNull(officialServiceOpenIssue("$entry?redirect_uri=http%3A%2F%2Fexample.test", denyCleartext))
        assertNull(officialServiceOpenIssue("$entry?redirect_uri=http%3A%2F%2Fexample.test&redirectUri=https%3A%2F%2Fexample.test", denyCleartext))
        assertNull(officialServiceOpenIssue("$entry?RedirectUri=http%3A%2F%2Fexample.test", denyCleartext))
        assertNull(officialServiceOpenIssue("$entry?redirectUri=base64fixture", denyCleartext))
        assertNotNull(officialServiceOpenIssue("https://ywtb.xjtu.edu.cn/dataService/H5/wechart/index.html", denyCleartext))
        assertNull(officialServiceOpenIssue("http://example.test/") { it == "example.test" })
    }
}
