package com.xjtu.toolbox.guard

import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** 手写的提前编译清单里，每一条都要对得上现有的代码。对不上的安装时不起作用，也不报错，只会让冷启动变慢。 */
class BaselineProfileGuardTest {
    private val rule = Regex("""^HSPL(com/xjtu/toolbox/[^;]+);""")

    /** 每个文件编译出来的类：`包/文件名` 和 `包/文件名Kt`。 */
    private val classes by lazy {
        Repo.production.filter { "/com/xjtu/toolbox/" in it.path }
            .map { "com/xjtu/toolbox/" + it.path.substringAfter("/com/xjtu/toolbox/").removeSuffix(".kt") }
            .flatMap { listOf(it, it + "Kt") }
    }

    @Test
    fun `清单里的每一条都有对应的代码`() {
        val stale = Repo.read("app/src/main/baseline-prof.txt").lines()
            .mapNotNull { rule.find(it)?.groupValues?.get(1) }
            .also { assertTrue(it.isNotEmpty(), "没有读到规则") }
            .filterNot(::matchesCode)
        assertNoViolations("提前编译清单里这几条已经没有对应的代码，搬走的改成新包名，删掉的一并删掉：", stale)
    }

    @Test
    fun `检查本身认得出失效的包名`() {
        assertFalse(matchesCode("com/xjtu/toolbox/ui/glass/coui/Coui*"))
        assertTrue(matchesCode("com/xjtu/toolbox/home/**"))
    }

    private fun matchesCode(pattern: String): Boolean {
        val regex = pattern.replace("ComposableSingletons$", "").split("**").joinToString(".*") { part ->
            part.split("*").joinToString("[^/]*", transform = Regex::escape)
        }.toRegex()
        return classes.any(regex::matches)
    }
}
