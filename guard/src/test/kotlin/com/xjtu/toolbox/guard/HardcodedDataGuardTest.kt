package com.xjtu.toolbox.guard

import kotlin.test.Test
import kotlin.test.assertEquals

/**
 * 大段文本和静态数据放成单独的文件，不写成 Kotlin 字符串（#1177，见 `docs/bundled-content.md`）。
 * 确需留在源码里的列进 [reviewed]，写明原因。
 */
class HardcodedDataGuardTest {
    /** 单条字符串和单个文件合计的上限，按写进 class 文件的字节数算。 */
    private val maxLiteralBytes = 2_500
    private val maxFileBytes = 12_000

    private val reviewed = mapOf(
        "shared/designsystem/src/commonMain/kotlin/com/xjtu/toolbox/ui/skin/CatTheme.kt" to
            "由 CatThemeTest 导出的主题快照（#1197）",
        "shared/model/src/commonMain/kotlin/com/xjtu/toolbox/platform/qr/QrCjkTables.kt" to
            "生成的二维码字符表，网页每帧同步解码，不能走挂起的 readBundledText",
        "shared/model/src/commonMain/kotlin/com/xjtu/toolbox/campusmap/CampusMapsGenerated.kt" to
            "生成的校区简图，多处同步调用",
        "web/src/wasmJsMain/kotlin/com/xjtu/toolbox/web/WebQrCamera.kt" to "@JsFun 只收编译期常量",
        "web/src/wasmJsMain/kotlin/com/xjtu/toolbox/web/WebArchiveIo.kt" to "@JsFun 只收编译期常量",
        "feature/termreport/src/commonMain/kotlin/com/xjtu/toolbox/termreport/YearReportHtml.kt" to
            "分散的 HTML 短串累加，样式已外置（#1195）",
        "feature/termreport/src/commonMain/kotlin/com/xjtu/toolbox/termreport/TermReportHtml.kt" to
            "分散的 HTML 短串累加，样式和脚本已外置（#1195）",
    )

    @Test
    fun `生产源码里没有未审查的超大字符串`() {
        val oversized = Repo.production.mapNotNull { file ->
            val size = measure(file.source)
            if (size.longest < maxLiteralBytes && size.total < maxFileBytes) null else file.path to size
        }.toMap()
        assertNoViolations(
            "按 docs/bundled-content.md 把这些内容移成单独的文件：",
            (oversized - reviewed.keys).map { (path, size) -> "$path  最长 ${size.longest} 字节，合计 ${size.total} 字节" },
        )
        assertNoStaleExceptions(reviewed.keys - oversized.keys)
    }

    @Test
    fun `检查本身量得准`() {
        fun measure(source: String): Size = measure(KotlinText(source))
        val long = "x".repeat(2600)

        assertEquals(Size(2600, 2600), measure("val a = \"\"\"$long\"\"\""))
        assertEquals(Size(3000, 3000), measure("val b = \"${"汉".repeat(1000)}\""))
        assertEquals(Size(0, 0), measure("// \"$long\"\n/* \"\"\"$long\"\"\" */"))
        assertEquals(Size(2600, 2600), measure("val c = \"\${\"$long\"}\""))
        assertEquals(Size(2600, 2600), measure("val d = \"\"\"\${\"$long\"}\"\"\""))
        assertEquals(Size(10, 15), measure("val e = \"\\\${\\\"\" + \"${"z".repeat(10)}\""))
    }

    private data class Size(val longest: Int, val total: Int)

    private fun measure(source: KotlinText): Size {
        val sizes = source.literals.map { literal -> literal.content.sumOf(::classFileBytes) }
        return Size(sizes.maxOrNull() ?: 0, sizes.sum())
    }

    /** class 文件用 Modified UTF-8 存字符串，空字符占两个字节。 */
    private fun classFileBytes(char: Char): Int = when (char.code) {
        in 0x01..0x7F -> 1
        in 0x00..0x7FF -> 2
        else -> 3
    }
}
