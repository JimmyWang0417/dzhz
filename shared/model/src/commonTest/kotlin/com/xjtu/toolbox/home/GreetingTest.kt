package com.xjtu.toolbox.home

import kotlinx.datetime.LocalTime
import kotlin.test.Test
import kotlin.test.assertEquals

/** 打招呼的分档边界。 */
class GreetingTest {

    @Test
    fun everyBandIncludingItsEdges() {
        assertEquals(GreetingPeriod.LATE_NIGHT, Greeting.period(LocalTime(0, 0)))
        assertEquals(GreetingPeriod.LATE_NIGHT, Greeting.period(LocalTime(3, 59)))
        assertEquals(GreetingPeriod.DAWN, Greeting.period(LocalTime(4, 0)))
        assertEquals(GreetingPeriod.DAWN, Greeting.period(LocalTime(6, 59)))
        assertEquals(GreetingPeriod.MORNING, Greeting.period(LocalTime(7, 0)))
        assertEquals(GreetingPeriod.MORNING, Greeting.period(LocalTime(8, 59)))
        assertEquals(GreetingPeriod.FORENOON, Greeting.period(LocalTime(9, 0)))
        assertEquals(GreetingPeriod.FORENOON, Greeting.period(LocalTime(10, 59)))
        assertEquals(GreetingPeriod.NOON, Greeting.period(LocalTime(11, 0)))
        assertEquals(GreetingPeriod.NOON, Greeting.period(LocalTime(12, 59)))
        assertEquals(GreetingPeriod.SIESTA, Greeting.period(LocalTime(13, 0)))
        assertEquals(GreetingPeriod.SIESTA, Greeting.period(LocalTime(13, 59)))
        assertEquals(GreetingPeriod.AFTERNOON, Greeting.period(LocalTime(14, 0)))
        assertEquals(GreetingPeriod.AFTERNOON, Greeting.period(LocalTime(17, 59)))
        assertEquals(GreetingPeriod.EVENING, Greeting.period(LocalTime(18, 0)))
        assertEquals(GreetingPeriod.EVENING, Greeting.period(LocalTime(21, 59)))
        assertEquals(GreetingPeriod.NIGHT, Greeting.period(LocalTime(22, 0)))
        assertEquals(GreetingPeriod.NIGHT, Greeting.period(LocalTime(23, 59)))
    }

}
