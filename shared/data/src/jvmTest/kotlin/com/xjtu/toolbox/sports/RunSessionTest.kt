package com.xjtu.toolbox.sports

import org.junit.Assert.*
import org.junit.Test

class RunSessionTest {
    @Test fun interruptionIsReportedOnceOnReturnToTheSamePage() {
        val notice = RunInterruptionNotice()
        assertFalse(notice.poll(true, true))
        notice.stopped()
        assertFalse(notice.poll(true, false))
        assertTrue(notice.poll(true, true))
        assertFalse(notice.poll(true, true))
        notice.stopped()
        assertFalse(notice.poll(false, false))
        assertFalse(notice.poll(true, true))
    }

    @Test fun onlySchoolRunPage() {
        val url = "https://tyxylp.xjtu.edu.cn/bdlp_h5_fitness_test/view/h5xajt/#/pages/run/runing"
        assertFalse(isRunPage(null))
        assertTrue(isRunPage(url))
        assertTrue(isRunPage(url.replace(".cn/", ".cn:443/")))
        assertFalse(isRunPage(url.replace(".cn/", ".cn:444/")))
        assertFalse(isRunPage(url.replace("h5xajt/", "h5xajt/../h5xajt/")))
        assertFalse(isRunPage(url.replace("h5xajt/", "wrong/?url=h5xajt/")))
        assertTrue(isRunPage("$url?test=1"))
        assertFalse(isRunPage(url.replace("https:", "http:")))
        assertFalse(isRunPage(url.replace(".cn/", ".cn.example.org/")))
        assertFalse(isRunPage(url.replace("h5xajt", "other")))
        assertFalse(isRunPage(url + "Else"))
    }

    @Test fun scriptChecksTheSameSchoolPageBeforeReadingFields() {
        assertTrue(readRunState.contains("location.origin !== \"https://tyxylp.xjtu.edu.cn\""))
        assertTrue(readRunState.contains("location.pathname !== \"/bdlp_h5_fitness_test/view/h5xajt/\""))
        assertTrue(readRunState.contains("#/pages/run/runing"))
    }

    @Test fun strictObservation() {
        assertEquals(true to 16L, parseRunObservation("[true,16]"))
        assertEquals(false to 0L, parseRunObservation("[false,0]"))
        for (raw in listOf(null, "null", "[1,1]", "[true,-1]", "[true,1.1]", "[true,1,2]",
            "[true,9223372036854775808]", "[true,00]", "[true,9007199254740992]")) assertNull(parseRunObservation(raw))
    }
}
