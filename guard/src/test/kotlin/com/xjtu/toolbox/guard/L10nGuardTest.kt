package com.xjtu.toolbox.guard

import kotlin.test.Test
import kotlin.test.assertEquals

/**
 * 界面文案写在各模块的 `l10n/zh-CN.json` 和 `en.json` 里，生产源码中不出现中文字符串。
 *
 * 所有模块默认都查，没迁移的列在 [exempt]。上游协议的关键字、只给模型或日志看的文字不用翻译：
 * 单行在行尾写 `// l10n-ignore`，整个文件在前 10 行内写 `// l10n-ignore-file`。
 */
class L10nGuardTest {
    private val chinese = Regex("[\u4e00-\u9fff]")

    /** 不查的模块和原因。 */
    private val exempt = mapOf(
        "feature/agent" to "未迁移",
        "feature/game" to "未迁移",
        "feature/termreport" to "未迁移",
        "harmony/client" to "未迁移（鸿蒙原生宿主错误提示与桥接文案）",
        "shared/model" to "未迁移，解析用的上游关键字和文案混在一起",
        "plugin/api" to "给插件作者的接口，不依赖盒子的文案表",
        "build-logic" to "构建日志，不进安装包",
        "testkit" to "测试用的假上游，不进安装包",
    )

    @Test
    fun `生产源码里没有写死的中文`() {
        val found = Repo.production
            .map { it to hardcoded(it.source) }
            .filter { (_, hits) -> hits.isNotEmpty() }
        assertNoViolations(
            "把这些文案移进模块的 l10n/*.json；上游协议的关键字在行尾加 // l10n-ignore：",
            found.filter { (file, _) -> file.module !in exempt }
                .flatMap { (file, hits) -> hits.map { (line, text) -> "${file.path}:$line  \"$text\"" } },
        )
        assertNoStaleExceptions(exempt.keys - found.map { (file, _) -> file.module }.toSet())
    }

    @Test
    fun `检查本身认得出写死的中文、模板里嵌套的字符串和豁免标记`() {
        val sample = """
            package demo
            // 注释里的中文不算
            /* 块注释里的中文
               也不算 */
            fun demo(ok: Boolean) {
                val bad = "未迁移的文案"
                val nested = "${'$'}{if (ok) "正常" else "缺勤"}"
                val `can't` = "反引号后的文案"
                val ignored = "上游爬虫字段" // l10n-ignore
                val okText = "English only"
            }
        """.trimIndent()
        assertEquals(
            listOf(6 to "未迁移的文案", 7 to "正常", 7 to "缺勤", 8 to "反引号后的文案"),
            hardcoded(KotlinText(sample)),
        )

        val ignoredFile = """
            // l10n-ignore-file
            package demo
            val keyword = "教务处"
        """.trimIndent()
        assertEquals(emptyList(), hardcoded(KotlinText(ignoredFile)))
    }

    /** 写死的中文（行号, 开头几个字）。 */
    private fun hardcoded(source: KotlinText): List<Pair<Int, String>> {
        if (source.raw.lineSequence().take(10).any { "l10n-ignore-file" in it }) return emptyList()
        return source.literals
            .filter { chinese.containsMatchIn(it.content) && "l10n-ignore" !in source.lineTextAt(it.start) }
            .map { source.lineOf(it.start) to it.content.trim().take(40) }
    }
}
