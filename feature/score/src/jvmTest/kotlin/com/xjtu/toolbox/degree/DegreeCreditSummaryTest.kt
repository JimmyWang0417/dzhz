package com.xjtu.toolbox.degree

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

class DegreeCreditSummaryTest {
    private val progress = DegreeBuilder.build(
        DegreeRaw(
            planCode = "mine", planName = "主修方案", required = 150.0, notes = "",
            groups = listOf(buildJsonObject {
                put("KZH", "core")
                put("FKZH", "-1")
                put("KZM", "专业核心课")
                put("ZSXDXF", 10)
            }),
            courses = emptyList(), report = null, grades = emptyList(),
        ),
    ).copy(counted = 64.0, inProgressCredits = 10.0)

    @Test
    fun 标题不预扣在修学分且图例说清扣除条件() {
        val summary = DegreeCreditSummary(progress, browsing = false)
        assertEquals("当前还差 86", summary.headline)
        assertEquals("计入在修后还差 76", summary.remainingLegend)
    }

    @Test
    fun 自选方案保留估算提示和小数学分() {
        val summary = DegreeCreditSummary(progress.copy(counted = 64.5), browsing = true)
        assertEquals("当前预计还差 85.5", summary.headline)
        assertEquals("计入在修后还差 75.5", summary.remainingLegend)
    }

    @Test
    fun 没有在修时只显示一次缺口() {
        val summary = DegreeCreditSummary(progress.copy(inProgressCredits = 0.0), browsing = false)
        assertEquals("当前还差 86", summary.headline)
        assertEquals("待修", summary.remainingLegend)
    }

    @Test
    fun 在修等于或超过缺口时保留实际在修学分并显示零缺口() {
        for (pending in listOf(5.0, 10.0)) {
            val summary = DegreeCreditSummary(progress.copy(counted = 145.0, inProgressCredits = pending), browsing = false)
            assertEquals("当前还差 5", summary.headline)
            assertEquals(pending, summary.pending)
            assertEquals("计入在修后还差 0", summary.remainingLegend)
        }
    }

    @Test
    fun 总学分已满时仍提示未达标课组() {
        val full = progress.copy(counted = 150.0)
        assertEquals("1 组没达标", DegreeCreditSummary(full, browsing = false).headline)
        assertNull(DegreeCreditSummary(full, browsing = false).remainingLegend)
        assertEquals("已修满", DegreeCreditSummary(full.copy(nodes = emptyList()), browsing = false).headline)
        assertEquals("预计已修满", DegreeCreditSummary(full, browsing = true).headline)
    }
}
