package com.xjtu.toolbox.schedule

import com.xjtu.toolbox.util.AppJson
import kotlin.test.Test
import kotlin.test.assertEquals

/** 5.0.8 崩在保存调课记录：别的类按类型取 [ScheduleChangeEvent] 的序列化器，读的是它的伴生对象。 */
class ScheduleChangeEventSerializationTest {
    @Test
    fun changeEventsSurviveARoundTrip() {
        val events = listOf(
            ScheduleChangeEvent(
                courseName = "高数", kind = ScheduleChangeEvent.Kind.CANCELLED,
                fromDay = 1, fromStartSection = 1, fromEndSection = 2, weeks = listOf(4),
            ),
        )
        assertEquals(events, AppJson.decodeFromString<List<ScheduleChangeEvent>>(AppJson.encodeToString(events)))
    }
}
