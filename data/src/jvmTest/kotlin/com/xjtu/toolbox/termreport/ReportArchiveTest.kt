package com.xjtu.toolbox.termreport

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull

class ReportArchiveTest {
    private class Files : ReportDocuments {
        val entries = mutableMapOf<String, String>()
        override fun read(name: String) = entries[name]
        override fun write(name: String, content: String) {
            entries[name] = content
        }
        override fun remove(name: String) {
            entries.remove(name)
        }
        override fun names(): Set<String> = entries.keys
    }

    @Test
    fun existingArchivesKeepTheirNamesAndVersionedTermMetadata() {
        val files = Files()
        files.write("2025-2026-2.html", "<html>archived</html>")
        files.write("2025-2026-2.txt", "old summary")
        files.write("2025-2026-2.meta.json", "{")
        val archive = ReportArchive(files)
        assertEquals(listOf("2025-2026-2"), archive.termCodes())
        assertEquals("<html>archived</html>", archive.loadTerm("2025-2026-2"))
        assertNull(archive.termMeta("2025-2026-2"))
        val meta = TermReportMeta("学期总结", gradesComplete = true)
        archive.saveTerm("2025-2026-2", "<html>revised</html>", meta)
        assertEquals(meta, archive.termMeta("2025-2026-2"))
        assertEquals("<html>revised</html>", archive.loadTerm("2025-2026-2"))
        assertFalse(files.entries.containsKey("2025-2026-2.txt"))
    }

    @Test
    fun yearReportsUseTheOriginalHtmlNamesAndHaveDistinctBackingStores() {
        val alice = ReportArchive(Files())
        val bob = ReportArchive(Files())
        alice.saveYear(2025, "<html>a</html>")
        alice.saveYear(2026, "<html>b</html>")
        assertEquals(listOf(2026, 2025), alice.years())
        assertEquals("<html>b</html>", alice.loadYear(2026))
        assertEquals(emptyList(), bob.years())
        assertNull(bob.loadYear(2026))
    }
}
