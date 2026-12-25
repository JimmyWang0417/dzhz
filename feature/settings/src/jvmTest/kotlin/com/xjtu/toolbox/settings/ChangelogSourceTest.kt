package com.xjtu.toolbox.settings

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

class ChangelogSourceTest {

    @Test
    fun `按 JSON 格式解析条目与已知问题`() {
        val src = """
            [
              {
                "version": "1.2.0",
                "items": [
                  ["A", "第一条"],
                  ["B", "第二条"]
                ],
                "issues": [
                  "某处仍有问题"
                ]
              },
              {
                "version": "1.1.0",
                "items": [
                  ["C", "旧条目"]
                ]
              }
            ]
        """.trimIndent()
        val parsed = ChangelogSource.parse(src)
        assertEquals(listOf("v1.2.0", "v1.1.0"), parsed.map { it.version })
        assertEquals(listOf("A 第一条", "B 第二条", "⚠️ 已知问题：某处仍有问题"), parsed[0].items)
        assertEquals(listOf("C 旧条目"), parsed[1].items)
    }

    @Test
    fun `非法 JSON 或字段不合法时 parse 返回空表且 parseVersions 抛异常`() {
        val invalidInputs = listOf(
            "not json",
            """{"version": "1.0.0", "items": []}""",
            """[{"version": "   ", "items": []}]""",
            """[{"version": "1.0.0", "items": [["A"]]}]""",
            """[{"version": "1.0.0", "items": [[1, "text"]]}]""",
            """[{"version": "1.0.0", "items": [], "issues": [123]}]""",
            """[{"version": "1.0.0", "items": [], "issues": null}]""",
        )
        for (invalid in invalidInputs) {
            assertEquals(emptyList(), ChangelogSource.parse(invalid), "预期返回空表：$invalid")
            assertFailsWith<Exception>("预期抛异常：$invalid") { ChangelogSource.parseVersions(invalid) }
        }
    }

    @Test
    fun `随包资源能解析出真实日志`() {
        val bundled = bundledChangelog()
        assertTrue(bundled.isNotEmpty(), "资源 content/changelog.json 没带进来或解析不出")
        assertTrue(bundled.all { it.items.isNotEmpty() }, "有条目解析成空：${bundled.filter { it.items.isEmpty() }.map { it.version }}")
    }
}
