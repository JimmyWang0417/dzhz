package io.github.xjtudzhz.pinyin

import io.github.xjtudzhz.pinyin.PinyinSearch.Kind
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class PinyinSearchTest {

    @Test
    fun eachReadingMatchesTableOrder() {
        for (code in PinyinTable.FIRST - 1..PinyinTable.LAST + 1) {
            val c = code.toChar()
            val expected = Pinyin.syllableIds(c)
            var visited = 0
            assertFalse(Pinyin.anyReading(c) { id ->
                assertEquals(expected[visited++], id)
                false
            })
            assertEquals(expected.size, visited)
        }
    }

    private fun kind(text: String, query: String, fuzzy: Boolean = true) = PinyinSearch.match(text, query, fuzzy)

    @Test
    fun readingsCoverPolyphones() {
        assertEquals(listOf("zhong"), Pinyin.readingsOf('中'))
        assertTrue(Pinyin.readingsOf('重').containsAll(listOf("zhong", "chong")))
        assertTrue(Pinyin.readingsOf('行').containsAll(listOf("xing", "hang")))
        assertEquals(listOf("lv"), Pinyin.readingsOf('绿').filter { it.startsWith("l") && it != "lu" })
        assertTrue(Pinyin.readingsOf('A').isEmpty())
        assertTrue(Pinyin.isHan('课'))
        assertFalse(Pinyin.isHan('a'))
    }

    @Test
    fun literalStillWorksAndRanksFirst() {
        assertEquals(Kind.Literal, kind("校园卡", "园卡"))
        assertEquals(Kind.Literal, kind("GPA 计算", "gpa"))
        assertEquals(Kind.Literal, kind("ＧＰＡ 计算", "gpa"))
        assertNull(kind("校园卡", ""))
        assertNull(kind("校园卡", "   "))
    }

    @Test
    fun fullPinyinInitialsAndMixed() {
        assertEquals(Kind.Pinyin, kind("课表", "kebiao"))
        assertEquals(Kind.Pinyin, kind("课表", "kebi"))       // 最后一个音节还没打完
        assertEquals(Kind.Pinyin, kind("课表", "keb"))
        assertEquals(Kind.Pinyin, kind("课表", "ke表"))
        assertEquals(Kind.Pinyin, kind("课表", "ke biao"))
        assertEquals(Kind.Pinyin, kind("课表", "ke'biao"))
        assertEquals(Kind.Initials, kind("课表", "kb"))
        assertEquals(Kind.Initials, kind("空教室", "kjs"))
        assertEquals(Kind.Initials, kind("空教室", "kongjs"))
        assertEquals(Kind.Initials, kind("中国", "zhg"))      // zh 作声母
        assertEquals(Kind.Pinyin, kind("查空教室", "kongjiao"))  // 中间一段也算
        assertEquals(Kind.Pinyin, kind("GPA 计算", "gpajisuan"))  // 中英混排、跳过空格
    }

    @Test
    fun polyphonesMatchEveryReading() {
        assertEquals(Kind.Pinyin, kind("重庆", "chongqing"))
        assertEquals(Kind.Pinyin, kind("重庆", "zhongqing"))
        assertEquals(Kind.Pinyin, kind("银行卡", "yinhangka"))
        assertEquals(Kind.Pinyin, kind("银行卡", "yinxingka"))
    }

    @Test
    fun fuzzySoundsAreOptIn() {
        assertEquals(Kind.Pinyin, kind("山东", "sandong"))
        assertEquals(Kind.Pinyin, kind("食堂", "shitan"))
        assertNull(kind("山东", "sandong", fuzzy = false))
        assertEquals(Kind.Pinyin, kind("音乐", "yingyue"))
        assertEquals(Kind.Pinyin, kind("绿", "lu"))           // ü 打成 u
    }

    @Test
    fun noFalsePositives() {
        assertNull(kind("课表", "k"))             // 单个字母只按原文比
        assertNull(kind("课表", "kebiaox"))
        assertNull(kind("课表", "biaoke"))        // 顺序不能反
        assertNull(kind("课 表", "kbx"))
        assertNull(kind("校园卡", "kebiao"))
        assertNull(kind("课程表", "kb"))          // 要连续：课程表 的首字母是 kcb
        assertEquals(Kind.Initials, kind("课程表", "kcb"))
    }

    @Test
    fun initialsOnlyOnShortText() {
        val long = "本学期期末考试安排已经发布，请同学们登录教务系统查看自己的课表和考场，按时参加考试。"
        assertTrue(long.length > PinyinSearch.INITIALS_MAX_TEXT)
        assertNull(kind(long, "kb"))
        assertEquals(Kind.Pinyin, kind(long, "kebiao"))
        assertEquals(Kind.Literal, kind(long, "课表"))
    }

    @Test
    fun bestMatchPicksTheMostDirect() {
        assertEquals(Kind.Literal, PinyinSearch.bestMatch(listOf("成绩查询", "GPA"), "gpa"))
        assertEquals(Kind.Pinyin, PinyinSearch.bestMatch(listOf("成绩查询", "绩点"), "chengji"))
        assertNull(PinyinSearch.bestMatch(emptyList(), "chengji"))
        assertTrue("成绩查询".matchesSearch("cjcx"))
        assertFalse("成绩查询".matchesSearch("kebiao"))
    }
}
