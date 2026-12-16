package com.xjtu.toolbox.util

import kotlin.test.Test
import kotlin.test.assertEquals

class SearchRankTest {
    private val names = listOf("课表", "Kebab", "空闲教室", "考勤")

    private fun search(query: String) = names.searchRanked(query) { listOf(it) }

    @Test fun literalBeforePinyinBeforeInitials() {
        // Kebab 原文命中，课表全拼命中；空闲教室、考勤都搜不到 ke
        assertEquals(listOf("Kebab", "课表"), search("ke"))
        // 全是首字母命中时保持原顺序
        assertEquals(listOf("空闲教室"), search("kxjs"))
    }

    @Test fun blankQueryFindsNothing() {
        assertEquals(emptyList(), search("  "))
    }
}
