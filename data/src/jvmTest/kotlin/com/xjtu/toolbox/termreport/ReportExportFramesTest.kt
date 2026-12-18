package com.xjtu.toolbox.termreport

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.test.runTest
import kotlin.test.*

class ReportExportFramesTest {
    private class Surface : ReportFrameSurface {
        val shown = mutableListOf<Pair<Int, Int>>()
        var finished: Boolean? = null
        var count = 2
        var started = false
        override suspend fun pageCount() = count
        override suspend fun start() { started = true }
        override suspend fun parts(page: Int, overlap: Int): Int {
            assertEquals(72, overlap)
            return if (page == 0) 2 else 1
        }
        override suspend fun show(page: Int, part: Int, overlap: Int): Boolean {
            assertEquals(72, overlap)
            shown += page to part
            return true
        }
        override fun finish(all: Boolean) { finished = all }
    }

    @Test fun longPageIsSplitAndFailureIsReportedOncePerPage() = runTest {
        val surface = Surface()
        val progress = mutableListOf<Pair<Int, Int>>()
        val files = mutableListOf<String>()
        val failed = ReportExportFrames.all(surface, { n, total -> progress += n to total }) { page, name ->
            files += name
            page != 1
        }
        assertEquals(listOf(1), failed)
        assertEquals(listOf("01-1.png", "01-2.png", "02.png"), files)
        assertEquals(listOf(0 to 0, 0 to 1, 1 to 0), surface.shown)
        assertEquals(listOf(1 to 2, 2 to 2), progress)
        assertEquals(true, surface.finished)
    }

    @Test fun cancelledCaptureRestoresOriginalPage() = runTest {
        val surface = Surface()
        assertFailsWith<CancellationException> {
            ReportExportFrames.all(surface, { _, _ -> fail() }) { _, _ -> throw CancellationException() }
        }
        assertEquals(true, surface.finished)
        assertEquals(1, surface.shown.size)
    }

    @Test fun currentFailureRestoresWithoutChangingPage() = runTest {
        val surface = Surface()
        assertFailsWith<IllegalStateException> { ReportExportFrames.current(surface) { error("capture") } }
        assertTrue(surface.started)
        assertEquals(false, surface.finished)
        assertTrue(surface.shown.isEmpty())
    }

    @Test fun emptyReportNeverEntersShareMode() = runTest {
        val surface = Surface().apply { count = 0 }
        assertTrue(ReportExportFrames.all(surface, { _, _ -> fail() }) { _, _ -> fail() }.isEmpty())
        assertFalse(surface.started)
    }
}
