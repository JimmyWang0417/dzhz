package com.xjtu.toolbox.zyxf

import com.xjtu.toolbox.agent.ToolReply
import com.xjtu.toolbox.agent.ZyxfWidget
import com.xjtu.toolbox.auth.StaleSessionOperation
import com.xjtu.toolbox.auth.withSessionGuard
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlin.test.*

class ZyxfAgentQueryTest {
    private val root = buildJsonObject { put("folder_id", -1) }
    private val directory = buildJsonObject { put("folder_id", 9) }
    private val keyword = buildJsonObject { put("keyword", "数学"); put("folder_id", 9) }
    private val rows = List(42) { ZyxfApi.Entry(it, "资料[$it]", isFolder = false, ext = "txt") }

    @Test fun searchPrefersKeywordAndKeepsFolderAndFileMetadata() = runTest {
        val query = ZyxfAgentQuery(
            search = {
                assertEquals("数学", it)
                ZyxfApi.searchQuery(it).result(200, """
                    {"folders":[{"id":2,"name":"数学"}],
                    "files":[{"id":4,"name":"试卷.pdf","ext":"pdf","folder_path":"数学/试卷","size":2048}],
                    "truncated":true}
                """.trimIndent())
            },
            folder = { _, _, _ -> fail() },
            breadcrumb = { fail() },
        )
        val result = query.query(keyword)
        assertContains(result.text, "服务端已截断")
        assertContains(result.text, "目录 ID 2")
        assertContains(result.text, "文件 ID 4")
        assertContains(result.text, "不可直接阅读")
        assertFalse("tap_to_download" in result.text)
        val card = assertIs<ZyxfWidget>(result.widget)
        assertEquals("数学", card.query)
        assertTrue(card.items.first().isFolder)
        assertEquals("数学/试卷", card.items.last().path)
        assertTrue(card.items.last().sizeText.isNotEmpty())
    }

    @Test fun rootUsesManualAscendingAndBrowseLimit() = runTest {
        val query = ZyxfAgentQuery(
            search = { fail() },
            folder = { id, sort, desc ->
                assertEquals(0, id)
                assertEquals(ZyxfApi.Sort.MANUAL, sort)
                assertFalse(desc)
                rows
            },
            breadcrumb = { fail() },
        )
        val result = query.query(root, canSave = true)
        assertContains(result.text, "根目录")
        assertContains(result.text, "还有 2 项")
        assertContains(result.text, "资料[39]")
        assertFalse("资料[40]" in result.text)
        assertTrue(result.text.endsWith("tap_to_download: true"))
        assertEquals(20, assertIs<ZyxfWidget>(result.widget).items.size)
    }

    @Test fun searchAndWidgetKeepSeparateLimits() = runTest {
        val query = ZyxfAgentQuery(
            search = { ZyxfApi.SearchResult(rows, false) },
            folder = { _, _, _ -> fail() },
            breadcrumb = { fail() },
        )
        val result = query.query(keyword)
        assertContains(result.text, "资料[24]")
        assertFalse("资料[25]" in result.text)
        assertEquals(20, assertIs<ZyxfWidget>(result.widget).items.size)
    }

    @Test fun emptyResultsAndBreadcrumbFailureKeepTheOriginalFallback() = runTest {
        val query = ZyxfAgentQuery(
            search = { ZyxfApi.SearchResult(emptyList(), false) },
            folder = { id, _, _ -> assertEquals(9, id); emptyList() },
            breadcrumb = { error("private") },
        )
        assertEquals(ToolReply.empty("keyword: 数学"), query.query(keyword).text)
        val result = query.query(directory)
        assertEquals("仲英学辅资料站 目录 9 是空的。", result.text)
        assertNull(result.widget)
    }

    @Test fun breadcrumbCancellationPropagatesAndNetworkFailuresAreRedacted() = runTest {
        val query = ZyxfAgentQuery(
            search = { error("private") },
            folder = { _, _, _ -> rows },
            breadcrumb = { throw CancellationException() },
        )
        assertFailsWith<CancellationException> { query.query(directory) }
        assertEquals(ToolReply.failed("list_zyxf", "request_failed"), query.query(keyword).text)
    }

    @Test fun staleDirectorySkipsBreadcrumbAndSearchDropsLateResults() = runTest {
        var current = true
        var paths = 0
        val query = ZyxfAgentQuery(
            search = { current = false; ZyxfApi.SearchResult(rows, false) },
            folder = { _, _, _ -> current = false; rows },
            breadcrumb = { paths++; "old" },
        )
        for (args in listOf(directory, keyword)) {
            current = true
            assertFailsWith<StaleSessionOperation> {
                withSessionGuard({ current }) { query.query(args) }
            }
        }
        assertEquals(0, paths)
    }

    @Test fun blankKeywordAndOmittedDirectoryUseTheSameRootQuery() = runTest {
        val query = ZyxfAgentQuery(
            search = { fail() },
            folder = { id, sort, desc ->
                assertEquals(0, id)
                assertEquals(ZyxfApi.Sort.MANUAL, sort)
                assertFalse(desc)
                rows
            },
            breadcrumb = { fail() },
        )
        val defaults = query.query(buildJsonObject {})
        val explicit = query.query(buildJsonObject { put("keyword", "  "); put("folder_id", 0) })
        assertEquals(defaults, explicit)
    }
}
