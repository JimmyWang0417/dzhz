package com.xjtu.toolbox.agent

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class PersonalDataHintsTest {
    @Test
    fun `认出手机号、身份证号和学号`() {
        assertEquals(listOf("手机号"), personalDataHints("""{"phone":"13812345678"}"""))
        assertEquals(listOf("身份证号"), personalDataHints("""{"id":"61010219990101123X"}"""))
        assertEquals(listOf("学号"), personalDataHints("""{"sid":"2203112345"}"""))
    }

    @Test
    fun `普通参数不报`() {
        assertEquals(emptyList(), personalDataHints("""{"query":"图书馆开放时间","limit":8,"date":"20261028"}"""))
    }

    private val own = OwnIdentity("2203112345", "张小明")

    @Test
    fun `普通网址直接打开，带长编号的也一样`() {
        for (url in listOf(
            "https://stranger.example/a?b=1", "https://xjtu.edu.cn.evil.example/", "https://news.example/2026010101.html",
            "https://t.example/987654321012345678", "https://example.com/%zz?q=%E5%BC%A0",
        )) assertNull(pageApproval(url, own), url)
        // 访客没有学号姓名可比
        assertNull(pageApproval("https://example.com/", OwnIdentity()))
    }

    @Test
    fun `网址里带着本人信息就问，写明带了哪几样，编码过也认得`() {
        val url = "https://example.com/?s=2203112345&n=%E5%BC%A0%E5%B0%8F%E6%98%8E"
        val asked = assertNotNull(pageApproval(url, own))
        assertEquals(ToolApproval.Kind.OUTBOUND, asked.kind)
        assertTrue(url in asked.detail && "学号、姓名" in asked.detail, asked.detail)
        for (name in listOf("张小明", "%25E5%25BC%25A0%25E5%25B0%258F%25E6%2598%258E", "%E5%BC%A0小%E6%98%8E&x=%zz")) {
            assertEquals(listOf("姓名"), personalDataInUrl("https://example.com/?n=$name", own), name)
        }
        assertEquals(listOf("疑似手机号"), personalDataInUrl("https://example.com/?p=%31%33812345678", own))
        assertEquals(listOf("疑似手机号"), personalDataInUrl("https://example.com/?p=8613812345678", own))
        assertEquals(listOf("疑似身份证号"), personalDataInUrl("https://example.com/61010219990101123X", own))
    }

    @Test
    fun `字母写的姓名要整个对上`() {
        val name = OwnIdentity(name = "Muhammad Ali")
        for (url in listOf("https://example.com/?n=MUHAMMAD+ALI", "https://example.com/?n=muhammad%20ali")) {
            assertEquals(listOf("姓名"), personalDataInUrl(url, name), url)
        }
        assertEquals(emptyList(), personalDataInUrl("https://www.alibaba.com/", OwnIdentity(name = "ALI")))
        assertEquals(emptyList(), personalDataInUrl("https://example.com/wangling", OwnIdentity(name = "Wang")))
    }

    @Test
    fun `用手机号登录时，按学籍里的学号比`() {
        assertEquals("2203112345", OwnIdentity.of("13812345678", "张小明", "", "2203112345").studentId)
        assertEquals("", OwnIdentity.of("13812345678", "张小明", null).studentId)
        assertEquals("2203112345", OwnIdentity.of("2203112345", "张小明").studentId)
    }

    @Test
    fun `读出来过的个人资料写进网址也要问，太短的常用词不算`() {
        val recorded = mapOf("东21-305" to "宿舍", "汉族" to "民族")
        assertEquals(listOf("宿舍"), personalDataInUrl("https://example.com/?d=%E4%B8%9C21-305", own, recorded))
        assertEquals(emptyList(), personalDataInUrl("https://example.com/%E6%B1%89%E6%97%8F", own, recorded))
    }
}
