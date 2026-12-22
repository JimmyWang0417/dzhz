package com.xjtu.toolbox.schedule

import java.io.File
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class ScheduleShareFileTest {
    @get:Rule val temporary = TemporaryFolder()

    @Test fun sameNameKeepsIndependentContentUntilTheReceiverReadsEachFile() {
        val files = mutableListOf<File>()
        val name = "秋季_日程.ics"
        for (value in listOf("first", "second")) {
            shareScheduleFile(temporary.root, name, value) { files += it }
        }
        assertNotEquals(files.first(), files.last())
        assertTrue(files.all { it.name == name && it.parentFile.parentFile == File(temporary.root, "exports") })
        assertEquals(listOf("first", "second"), files.map { it.readText() })
    }

    @Test fun rejectedNamesAndFailedLaunchLeaveNoPrivateCalendarBehind() {
        assertThrows(IllegalArgumentException::class.java) {
            shareScheduleFile(temporary.root, "../escape.ics", "invalid") { fail() }
        }
        assertTrue(temporary.root.list().orEmpty().isEmpty())
        assertThrows(IllegalStateException::class.java) {
            shareScheduleFile(temporary.root, "秋季.ics", "private") { error("cannot launch") }
        }
        assertTrue(File(temporary.root, "exports").list().orEmpty().isEmpty())
    }
}
