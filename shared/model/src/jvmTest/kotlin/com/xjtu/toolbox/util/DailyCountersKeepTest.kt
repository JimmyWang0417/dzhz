package com.xjtu.toolbox.util

import com.xjtu.toolbox.account.AccountContext
import com.xjtu.toolbox.platform.keyValueStore
import com.xjtu.toolbox.platform.keyValueStoreRootOverride
import kotlinx.datetime.LocalDate
import java.nio.file.Files
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals

class DailyCountersKeepTest {
    private val previous = keyValueStoreRootOverride

    @BeforeTest fun setUp() { keyValueStoreRootOverride = Files.createTempDirectory("daily-counters-").toFile() }
    @AfterTest fun tearDown() {
        keyValueStoreRootOverride = previous
        AccountContext.activeAccountId = null
    }

    @Test
    fun `按账号分开记，以前混在一起的归第一个用到的账号，只归一次`() = kotlinx.coroutines.runBlocking {
        val name = "split_${System.nanoTime()}"
        val day = LocalDate(2026, 12, 1)
        fun total(account: String?): Long {
            AccountContext.activeAccountId = account
            return DailyCounters(name, perAccount = true).between(day, day).sumOf { it.third }
        }
        DailyCounters(name).add("2048", 5, day)
        AccountContext.activeAccountId = "a"
        DailyCounters(name, perAccount = true).add("2048", 2, day)
        assertEquals(7L, total("a"))
        assertEquals(0L, total("b"))
        // 冷启动还没认出账号时记的，之后并进来
        AccountContext.activeAccountId = null
        DailyCounters(name, perAccount = true).add("2048", 1, day)
        // 正在加的账号还没登录成功：失败会清掉它的数据，先不给它
        AccountContext.verifying("c") {
            AccountContext.activeAccountId = "c"
            DailyCounters(name, perAccount = true).add("2048", 1, day)
        }
        keyValueStore(name + "_c").clear()
        assertEquals(9L, total("a"))
        // 更新前导出的存档又导回来
        DailyCounters(name).add("2048", 5, day)
        assertEquals(9L, total("a"))
        assertEquals(0L, total("b"))
    }

    @Test
    fun `并到一半被杀掉，下次接着做，不加两遍也不给错人`() {
        val name = "crash_${System.nanoTime()}"
        val day = LocalDate(2026, 12, 1)
        // 已经写进 a 那份、原来的还没清
        keyValueStore(name).putString("counts", """{"$day|2048":5}""")
        keyValueStore(name).putString("claim", "_a|n1")
        keyValueStore(name + "_a").putString("counts", """{"$day|2048":5,"@n1":0}""")
        fun total(account: String): Long {
            AccountContext.activeAccountId = account
            return DailyCounters(name, perAccount = true).between(day, day).sumOf { it.third }
        }
        assertEquals(0L, total("b"))
        assertEquals(5L, total("a"))
    }

    @Test
    fun `次年底重算年度手账时，前一年年初的记录还在`() {
        val counters = DailyCounters("keep_${System.nanoTime()}")
        counters.add("open", 3, LocalDate(2026, 1, 1))
        counters.add("open", 1, LocalDate(2027, 12, 25))
        assertEquals(3L, counters.between(LocalDate(2026, 1, 1), LocalDate(2026, 12, 31)).sumOf { it.third })
    }
}
