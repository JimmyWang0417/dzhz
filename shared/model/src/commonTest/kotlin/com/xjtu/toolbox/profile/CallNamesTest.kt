package com.xjtu.toolbox.profile

import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlinx.datetime.DatePeriod
import kotlinx.datetime.LocalDate
import kotlinx.datetime.plus
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals

class CallNamesTest {
    @Test
    fun theGivenNameIsSuggestedWhenTheSurnameIsCertain() {
        for (name in listOf("张建国", "欧阳建国", " 张建国 ", "张 建国", "欧阳\u3000建国")) assertEquals("建国", callNameOf(name), name)
        assertEquals("高峰", callNameOf("王高峰"))
    }

    @Test
    fun nothingIsSuggestedWhenItIsNot() {
        val names = listOf(
            "张伟", "欧阳雪", "欧阳锋", "司马", // 只剩一个字，或者没有名字
            "张王易阳", "陈方安生", "田中太郎", // 四个字，不是复姓
            "萨日娜", "阿依古丽", "万俟雪", "白玛措", // 表外的姓
            "迪丽热巴·迪力木拉提", "买买提•艾力", "阿里・汗", "阿里．汗", "John Smith", "张A国", // 间隔号、字母
            "张\uE000国", "张\u3400国", "张\uD840\uDC00国", // 私有区字符、生僻字
            "2223312345", "",
        )
        for (name in names) assertEquals(name, callNameOf(name), name)
    }

    @Test
    fun theChoiceStaysWithItsAccount() {
        val mine = "call_${Random.nextLong()}"
        val other = "call_${Random.nextLong()}"
        CallNames.setCustom(mine, "  小张\n你好  ")
        assertEquals("小张 你好", CallNames.of(mine, "张建国"))
        assertEquals("张建国", CallNames.of(other, "张建国"))
        for ((mode, name) in listOf(CallNameMode.GIVEN to "建国", CallNameMode.FULL to "张建国", CallNameMode.HIDDEN to "")) {
            CallNames.set(mine, mode)
            assertEquals(name, CallNames.of(mine, "张建国"))
        }
    }

    @Test
    fun theLimitIsByWidthAndOnlyForCustomNames() {
        assertEquals("张".repeat(12), CallNames.clean("张".repeat(13)))
        assertEquals("a".repeat(24), CallNames.clean("a".repeat(30)))
        assertEquals("张".repeat(11) + "ab", CallNames.clean("张".repeat(11) + "abc"))
        val long = "迪丽热巴·迪力木拉提·买买提江·阿卜杜热合曼"
        assertEquals(long, CallNames.of("call_${Random.nextLong()}", long))
    }

    @Test
    fun anEmptyCustomNameFallsBackToTheDefault() {
        val account = "call_${Random.nextLong()}"
        val before = CallNames.of(account, "张建国")
        CallNames.setCustom(account, "   ")
        assertEquals(before, CallNames.of(account, "张建国"))
    }

    @Test
    fun theRealNameOnlyReachesTheAgentWhenChosen() {
        val account = "call_${Random.nextLong()}"
        assertEquals("", CallNames.forAgent(account, "张建国"))
        CallNames.setCustom(account, " ")
        assertEquals("", CallNames.forAgent(account, "张建国"))
        CallNames.set(account, CallNameMode.GIVEN)
        assertEquals("建国", CallNames.forAgent(account, "张建国"))
        CallNames.set(account, CallNameMode.FULL)
        assertEquals("张伟", CallNames.forAgent(account, "张伟"))
        CallNames.setCustom(account, "小张")
        assertEquals("小张", CallNames.forAgent(account, "张伟"))
    }

    private val monday = LocalDate(2027, 1, 4)
    private fun day(n: Int) = monday.plus(DatePeriod(days = n))

    @Test
    fun theQuestionStopsAfterThreeDaysOnScreen() {
        val account = "call_${Random.nextLong()}"
        for (n in listOf(0, 1, 5)) {
            assertTrue(CallNames.shouldAsk(account, day(n)))
            repeat(2) { CallNames.asked(account, day(n)) }
            assertTrue(CallNames.shouldAsk(account, day(n)), "当天一直在")
        }
        assertFalse(CallNames.shouldAsk(account, day(6)))
    }

    @Test
    fun anyAnswerEndsTheQuestion() {
        val opened = "call_${Random.nextLong()}"
        CallNames.answered(opened)
        assertFalse(CallNames.shouldAsk(opened, monday))
        val chosen = "call_${Random.nextLong()}"
        CallNames.set(chosen, CallNameMode.FULL)
        assertFalse(CallNames.shouldAsk(chosen, monday))
        assertFalse(CallNames.shouldAsk(null, monday))
    }
}
