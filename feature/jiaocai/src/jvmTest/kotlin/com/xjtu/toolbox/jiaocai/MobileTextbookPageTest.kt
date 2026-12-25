package com.xjtu.toolbox.jiaocai

import com.xjtu.toolbox.jiaocai1.Jiaocai1ShelfRecord
import com.xjtu.toolbox.jiaocai1.Jiaocai1SignedOutException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.test.runTest
import kotlin.test.*

class MobileTextbookPageTest {
    @Test fun guestSearchRequiresARealSession() = runTest {
        assertFailsWith<Jiaocai1SignedOutException> { SignedOutJiaocaiSource.search("数学") }
    }

    @Test fun cancelledPickerAndCancelledScopeStaySilent() = runTest {
        val messages = mutableListOf<String>()
        importShelfPdf({ it.message }, messages::add) { null }
        val cancellation = CancellationException("cancelled")
        assertSame(cancellation, assertFailsWith<CancellationException> {
            importShelfPdf({ it.message }, messages::add) { throw cancellation }
        })
        assertTrue(messages.isEmpty())
    }

    @Test fun importReportsOnlyCommittedTitleOrApprovedFailureText() = runTest {
        val messages = mutableListOf<String>()
        importShelfPdf({ null }, messages::add) {
            Jiaocai1ShelfRecord("local:1", "数学", "", "", 12, 0, 0, 0)
        }
        importShelfPdf({ null }, messages::add) { error("/private/cache/input.pdf") }
        importShelfPdf({ "文件无法读取" }, messages::add) { error("io") }
        assertEquals(listOf("已将「数学」加入书架", "导入 PDF 失败", "文件无法读取"), messages)
    }
}
