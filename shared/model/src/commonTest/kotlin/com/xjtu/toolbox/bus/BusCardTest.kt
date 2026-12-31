package com.xjtu.toolbox.bus

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlinx.datetime.LocalDate

class BusCardTest {
    private val day = LocalDate(2026, 12, 28)
    private fun run(time: String, from: String, to: String, category: String = "创新港班车") =
        BusRun("1号线($from-$to)", time, category, 45, 30, "陕A", from, to, listOf(BusStop(from, time), BusStop(to)))

    @Test
    fun `卡片按选中的筛选挑班次，隔天的时刻表不算数`() {
        val runs = listOf(run("08:00", "思源", "创新港"), run("09:00", "创新港", "思源"), run("10:00", "思源", "曲江", "兴庆班车"))
        assertEquals(listOf("08:00"), BusCardFilter("思源到创新港", "创新港班车").pick(runs).map { it.time })
        assertEquals(3, BusCardFilter().pick(runs).size)
        // 选的时候还没有分类，用的是线路名
        assertEquals(listOf("09:00"), BusCardFilter(category = "1号线(创新港-思源)").pick(runs).map { it.time })
        BusCardStore.save(day, runs)
        assertEquals(listOf(0, 0, 0), BusCardStore.runs(day)?.map { it.seats })
        assertNull(BusCardStore.runs(LocalDate(2026, 12, 29)))
    }
}
