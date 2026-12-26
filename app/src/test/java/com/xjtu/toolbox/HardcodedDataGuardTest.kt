package com.xjtu.toolbox

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * 防止大段硬编码文本与静态数据回流源码（见 issue #1177）。
 *
 * - 大段文本与静态数据请放成独立文件（见 `docs/bundled-content.md`），确需留在 Kotlin 里的必须在 [reviewedLargeStrings] 写明原因。
 * - `sk-` 密钥形态守卫独立在 `SecretLiteralGuardTest`。
 * - 放在 `:app` 的理由同 [PlainTextButtonGuardTest]：只改单个 feature 的 PR 也会跑这里的单测。
 */
class HardcodedDataGuardTest {

    /** 单条字符串字面量的 Modified UTF-8 上限（字节）。 */
    private val maxSingleLiteralBytes = 2_500

    /** 单文件累计字符串字面量的 Modified UTF-8 上限（字节）。 */
    private val maxFileTotalLiteralBytes = 12_000

    /** 经复核仍需留在 Kotlin 源码中的超大字符串文件（路径 -> 原因）。 */
    private val reviewedLargeStrings = mapOf(
        "shared/designsystem/src/commonMain/kotlin/com/xjtu/toolbox/ui/skin/CatTheme.kt" to
            "由 CatThemeTest 从 jvmTest 导出的主题快照，#1197 合入；如需外置请单开事项",
        "shared/model/src/commonMain/kotlin/com/xjtu/toolbox/platform/qr/QrCjkTables.kt" to
            "生成器产出的高频同步 QR 字符集码表，wasmJs 每帧同步解码，不走 suspend readBundledText",
        "shared/model/src/commonMain/kotlin/com/xjtu/toolbox/campusmap/CampusMapsGenerated.kt" to
            "生成器产出的校区简图，多处同步调用（含 SmartArbiter，PR #1209 正在修改）",
        "feature/library/src/commonMain/kotlin/com/xjtu/toolbox/library/PlanMapsGenerated.kt" to
            "由拆分 PR #1222 迁出为 content/library-plans.json，合入后可移除此白名单项",
        "data/src/commonMain/kotlin/com/xjtu/toolbox/termreport/ProjectStorySnapshot.kt" to
            "由拆分 PR #1222 迁出为 termreport/project-story-snapshot.json，合入后可移除此白名单项",
        "desktop/src/main/kotlin/com/xjtu/toolbox/desktop/web/MergeGamePage.kt" to
            "由拆分 PR #1222 迁出为 desktop/merge-bridge.js，合入后可移除此白名单项",
        "shared/designsystem/src/commonMain/kotlin/com/xjtu/toolbox/ui/glass/coui/CouiEdge.kt" to
            "commonMain 同步编译的 AGSL/SkSL 着色器（MPL 2.0 COUI-Kit），无法走 suspend 资源读取",
        "shared/designsystem/src/commonMain/kotlin/com/xjtu/toolbox/ui/glass/coui/CouiFloatingShader.kt" to
            "commonMain 同步编译的 AGSL/SkSL 着色器（MPL 2.0 COUI-Kit）",
        "shared/designsystem/src/commonMain/kotlin/com/xjtu/toolbox/ui/glass/coui/CouiCausticShader.kt" to
            "commonMain 同步编译的 AGSL/SkSL 着色器（MPL 2.0 COUI-Kit）",
        "shared/designsystem/src/commonMain/kotlin/com/xjtu/toolbox/ui/glass/coui/CouiGradientBlur.kt" to
            "commonMain 同步编译的 AGSL/SkSL 着色器模板（含 kernelRadius 编译期常量）",
        "shared/designsystem/src/commonMain/kotlin/com/xjtu/toolbox/ui/glass/coui/CouiSpotlight.kt" to
            "commonMain 同步编译的 AGSL/SkSL 着色器（MPL 2.0 COUI-Kit）",
        "shared/designsystem/src/commonMain/kotlin/com/xjtu/toolbox/ui/glass/coui/CouiContour.kt" to
            "commonMain 同步编译的 AGSL/SkSL 着色器（MPL 2.0 COUI-Kit）",
        "shared/designsystem/src/commonMain/kotlin/com/xjtu/toolbox/ui/effect/PrivacyVeil.kt" to
            "commonMain 同步编译的 AGSL/SkSL 着色器（Apache-2.0 Mochi）",
        "shared/designsystem/src/commonMain/kotlin/com/xjtu/toolbox/ui/components/WallpaperGlass.kt" to
            "commonMain 同步编译的液态壁纸玻璃着色器",
        "web/src/wasmJsMain/kotlin/com/xjtu/toolbox/web/WebQrCamera.kt" to
            "@JsFun 强制要求编译期常量字符串字面量",
        "web/src/wasmJsMain/kotlin/com/xjtu/toolbox/web/WebArchiveIo.kt" to
            "@JsFun 强制要求编译期常量字符串字面量",
        "testkit/src/main/kotlin/com/xjtu/toolbox/jwxt/JwxtFakeUpstream.kt" to
            "仅测试模块 :testkit 使用的假上游夹具，含常量插值，不进入安装包",
        "feature/termreport/src/commonMain/kotlin/com/xjtu/toolbox/termreport/YearReportHtml.kt" to
            "分散的 HTML 模板短串累加（CSS 已由 #1195 外置），最大单串不足 1 KB",
        "feature/termreport/src/commonMain/kotlin/com/xjtu/toolbox/termreport/TermReportHtml.kt" to
            "分散的 HTML 模板短串累加（CSS/JS 已由 #1195 外置），最大单串不足 1 KB",
        "data/src/commonMain/kotlin/com/xjtu/toolbox/agent/AgentTool.kt" to
            "分散的短工具说明与 Schema 文案累加（最大单串不足 200 B）",
    )

    @Test
    fun `生产源码不许新增未审查的超大硬编码字符串`() {
        val repoRoot = File("..").canonicalFile
        val sources = productionKotlinFiles(repoRoot)
        assertTrue("没扫到生产源码，仓库根认错了：$repoRoot", sources.size > 500)
        val offenders = sources.mapNotNull { file ->
            val path = file.relativeTo(repoRoot).invariantSeparatorsPath
            if (path in reviewedLargeStrings) return@mapNotNull null
            val stats = measureStringLiterals(file.readText())
            if (stats.maxSingleBytes >= maxSingleLiteralBytes || stats.totalBytes >= maxFileTotalLiteralBytes) {
                "$path (max=${stats.maxSingleBytes} B, total=${stats.totalBytes} B)"
            } else {
                null
            }
        }
        assertTrue(
            "这些文件含超大硬编码字符串，请按 docs/bundled-content.md 迁出为独立文件：\n" +
                offenders.joinToString("\n"),
            offenders.isEmpty(),
        )
    }

    @Test
    fun `扫描器本身能识别超长字符串与多字节字符`() {
        val raw = "val a = \"\"\"" + "x".repeat(2600) + "\"\"\""
        val rawStats = measureStringLiterals(raw)
        assertEquals(2600, rawStats.maxSingleBytes)
        assertEquals(2600, rawStats.totalBytes)

        val cjk = "val b = \"" + "汉".repeat(1000) + "\""
        val cjkStats = measureStringLiterals(cjk)
        assertEquals(3000, cjkStats.maxSingleBytes)

        val commentsOnly = "// \"" + "x".repeat(4000) + "\"\n/* \"\"\"" + "y".repeat(4000) + "\"\"\" */"
        assertEquals(0, measureStringLiterals(commentsOnly).totalBytes)

        val nested = "val c = \"\${\"" + "x".repeat(2600) + "\"}\""
        val nestedStats = measureStringLiterals(nested)
        assertEquals(2600, nestedStats.maxSingleBytes)
        assertEquals(2600, nestedStats.totalBytes)
        assertTrue(nestedStats.maxSingleBytes >= maxSingleLiteralBytes)

        val nestedRaw = "val d = \"\"\"\${\"" + "y".repeat(2600) + "\"}\"\"\""
        val nestedRawStats = measureStringLiterals(nestedRaw)
        assertEquals(2600, nestedRawStats.maxSingleBytes)
        assertEquals(2600, nestedRawStats.totalBytes)

        val escapedDollar = "val e = \"\\\${\\\"\" + \"" + "z".repeat(10) + "\""
        val escapedStats = measureStringLiterals(escapedDollar)
        assertEquals(10, escapedStats.maxSingleBytes)
        assertEquals(15, escapedStats.totalBytes)
    }

    private data class LiteralStats(val maxSingleBytes: Int, val totalBytes: Int)

    private class LiteralAccumulator {
        var maxSingleBytes: Int = 0
        var totalBytes: Int = 0

        fun record(bytes: Int) {
            if (bytes > maxSingleBytes) maxSingleBytes = bytes
            totalBytes += bytes
        }
    }

    private fun modifiedUtf8CharBytes(ch: Char): Int =
        when {
            ch.code in 0x0001..0x007F -> 1
            ch.code == 0x0000 || ch.code <= 0x07FF -> 2
            else -> 3
        }

    private fun measureStringLiterals(src: String): LiteralStats {
        val acc = LiteralAccumulator()
        scanCode(src, start = 0, stopAtClosingBrace = false, acc = acc)
        return LiteralStats(acc.maxSingleBytes, acc.totalBytes)
    }

    private fun scanCode(
        src: String,
        start: Int,
        stopAtClosingBrace: Boolean,
        acc: LiteralAccumulator,
    ): Int {
        var braceDepth = if (stopAtClosingBrace) 1 else 0
        var i = start
        val n = src.length
        while (i < n) {
            when {
                src.startsWith("//", i) -> i = skipLineComment(src, i)
                src.startsWith("/*", i) -> i = skipBlockComment(src, i)
                src.startsWith("\"\"\"", i) -> i = readRawString(src, i, acc)
                src[i] == '"' -> i = readQuotedString(src, i, acc)
                src[i] == '\'' -> i = skipCharLiteral(src, i)
                stopAtClosingBrace && src[i] == '{' -> {
                    braceDepth++
                    i++
                }
                stopAtClosingBrace && src[i] == '}' -> {
                    braceDepth--
                    if (braceDepth == 0) return i + 1
                    i++
                }
                else -> i++
            }
        }
        return i
    }

    private fun skipLineComment(src: String, start: Int): Int {
        val end = src.indexOf('\n', start + 2)
        return if (end < 0) src.length else end + 1
    }

    private fun skipBlockComment(src: String, start: Int): Int {
        var depth = 1
        var i = start + 2
        while (i < src.length && depth > 0) {
            when {
                src.startsWith("/*", i) -> {
                    depth++
                    i += 2
                }
                src.startsWith("*/", i) -> {
                    depth--
                    i += 2
                }
                else -> i++
            }
        }
        return i
    }

    private fun readRawString(src: String, start: Int, acc: LiteralAccumulator): Int {
        var i = start + 3
        var bytes = 0
        while (i < src.length) {
            when {
                src.startsWith("\"\"\"", i) -> {
                    val quoteStart = i
                    while (i < src.length && src[i] == '"') i++
                    bytes += i - quoteStart - 3
                    acc.record(bytes)
                    return i
                }
                src.startsWith("\${", i) -> i = scanCode(src, i + 2, stopAtClosingBrace = true, acc = acc)
                else -> {
                    bytes += modifiedUtf8CharBytes(src[i])
                    i++
                }
            }
        }
        acc.record(bytes)
        return i
    }

    private fun readQuotedString(src: String, start: Int, acc: LiteralAccumulator): Int {
        var i = start + 1
        var bytes = 0
        while (i < src.length && src[i] != '"') {
            when {
                src[i] == '\\' && i + 1 < src.length -> {
                    bytes += modifiedUtf8CharBytes(src[i]) + modifiedUtf8CharBytes(src[i + 1])
                    i += 2
                }
                src.startsWith("\${", i) -> i = scanCode(src, i + 2, stopAtClosingBrace = true, acc = acc)
                else -> {
                    bytes += modifiedUtf8CharBytes(src[i])
                    i++
                }
            }
        }
        acc.record(bytes)
        return if (i < src.length) i + 1 else i
    }

    private fun skipCharLiteral(src: String, start: Int): Int {
        var i = start + 1
        while (i < src.length && src[i] != '\'') {
            i += if (src[i] == '\\' && i + 1 < src.length) 2 else 1
        }
        return if (i < src.length) i + 1 else i
    }

    private val skipDirs = setOf("build", ".gradle", ".git", "node_modules", "thirdparty", ".kotlin", ".idea")

    private fun productionKotlinFiles(root: File): List<File> =
        root.walkTopDown()
            .onEnter { dir -> dir == root || (!dir.name.startsWith(".") && dir.name !in skipDirs) }
            .filter { file ->
                if (!file.isFile || file.extension != "kt") return@filter false
                val parts = file.relativeTo(root).invariantSeparatorsPath.split('/')
                val srcIdx = parts.indexOf("src")
                srcIdx >= 0 && srcIdx + 1 < parts.size &&
                    (parts[srcIdx + 1] == "main" || parts[srcIdx + 1].endsWith("Main"))
            }
            .toList()
}
