package com.xjtu.toolbox.community

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** 发帖正文里诊断块的拆、接：输入框只显示用户写的，改字时诊断块原样接回末尾。 */
class DiagnosticsBodyTest {

    private val info = "app版本：1.0\n<details><summary>最近一次崩溃日志</summary>\n\n```\nboom\n```\n</details>"

    @Test
    fun `附上之后拆得回来，用户写的和诊断块分开`() {
        val body = withDiagnostics("有个问题", info)
        val (written, block) = splitDiagnostics(body)
        assertEquals("有个问题", written)
        assertTrue(block!!.startsWith("> ### 诊断信息"))
        assertTrue(hasDiagnostics(body))
    }

    @Test
    fun `输入框里的行尾换行、空正文都原样来回`() {
        val block = splitDiagnostics(withDiagnostics("x", info)).second
        for (written in listOf("", "a", "a\n", "a\n\n", "\n", "多行\n正文")) {
            assertEquals(written to block, splitDiagnostics(joinDiagnostics(written, block)), "「$written」")
        }
    }

    @Test
    fun `没附诊断、或诊断标题后面还有用户的字，不拆`() {
        assertNull(splitDiagnostics("普通正文").second)
        val handEdited = withDiagnostics("正文", info) + "\n\n后来又补了一句"
        assertEquals(handEdited to null, splitDiagnostics(handEdited))
    }
}
