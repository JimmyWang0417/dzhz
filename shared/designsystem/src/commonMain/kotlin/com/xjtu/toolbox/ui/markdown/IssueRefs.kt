package com.xjtu.toolbox.ui.markdown

import androidx.compose.runtime.Composable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import com.xjtu.toolbox.community.GithubRefKind

/** 正文里 `#编号`、`GH-编号` 的类型查询；查到的才换成链接。社区页提供，别处没有就只认完整链接。 */
interface IssueRefs {
    val kinds: Map<Int, GithubRefKind>
    fun request(numbers: Set<Int>)
}

val LocalIssueRefs = staticCompositionLocalOf<IssueRefs?> { null }

/** 社区详情图可注入交互修饰，其他 Markdown 可保持只读。 */
val LocalMarkdownImageModifier = staticCompositionLocalOf<(@Composable (url: String) -> Modifier)?> { null }

/** 列表缩略图的缓存键也给详情正文做加载占位。 */
fun markdownThumbCacheKey(url: String) = "thumb:$url"

/** 只改代码块和行内代码以外的文字。 */
internal fun mapOutsideCode(markdown: String, transform: (String) -> String): String =
    mapOutsideCodeIn(markdown) { text, _ -> transform(text) }

/** 同 [mapOutsideCode]，[transform] 另外拿到这段文字所在的整行。 */
internal fun mapOutsideCodeIn(markdown: String, transform: (text: String, line: String) -> String): String {
    val out = StringBuilder(markdown.length + 32)
    var fenced = false
    markdown.split('\n').forEachIndexed { i, line ->
        if (i > 0) out.append('\n')
        val trimmed = line.trimStart()
        if (trimmed.startsWith("```") || trimmed.startsWith("~~~")) {
            fenced = !fenced
            out.append(line)
            return@forEachIndexed
        }
        if (fenced) { out.append(line); return@forEachIndexed }
        // 按反引号切开，奇数段是行内代码
        line.split('`').forEachIndexed { j, part ->
            if (j > 0) out.append('`')
            out.append(if (j % 2 == 1) part else transform(part, line))
        }
    }
    return out.toString()
}

internal val ISSUE_REF = Regex("""(^|[\s(（，。、：；！？])#(\d{1,7})(?![\w-])""")
internal val GH_REF = Regex("""(^|[\s(（，。、：；！？])GH-(\d{1,7})(?![\w-])""")

/** 正文里出现的 `#编号`、`GH-编号`，代码里的不算。社区列表拿它给 [IssueRefs] 预取。 */
fun issueNumbersIn(markdown: String): Set<Int> {
    if ('#' !in markdown && "GH-" !in markdown) return emptySet()
    val found = linkedSetOf<Int>()
    mapOutsideCode(markdown) { text ->
        ISSUE_REF.findAll(text).forEach { m -> m.groupValues[2].toIntOrNull()?.let(found::add) }
        GH_REF.findAll(text).forEach { m -> m.groupValues[2].toIntOrNull()?.let(found::add) }
        text
    }
    return found
}
