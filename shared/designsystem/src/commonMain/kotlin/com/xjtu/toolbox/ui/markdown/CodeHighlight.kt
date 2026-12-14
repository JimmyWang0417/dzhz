package com.xjtu.toolbox.ui.markdown

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import dev.snipme.highlights.Highlights
import dev.snipme.highlights.model.ColorHighlight
import dev.snipme.highlights.model.SyntaxLanguage
import dev.snipme.highlights.model.SyntaxTheme

/** 围栏信息串 → 高亮语言；映射不到的（json、yaml、mermaid…）返回 null，按普通文字画。 */
internal fun fenceLanguage(info: String): SyntaxLanguage? = when (info.trim().lowercase()) {
    "kotlin", "kt", "kts" -> SyntaxLanguage.KOTLIN
    "java" -> SyntaxLanguage.JAVA
    "python", "py" -> SyntaxLanguage.PYTHON
    "javascript", "js", "jsx" -> SyntaxLanguage.JAVASCRIPT
    "typescript", "ts", "tsx" -> SyntaxLanguage.TYPESCRIPT
    "bash", "sh", "shell", "zsh" -> SyntaxLanguage.SHELL
    "go", "golang" -> SyntaxLanguage.GO
    "c", "h" -> SyntaxLanguage.C
    "cpp", "c++", "cc", "hpp" -> SyntaxLanguage.CPP
    "csharp", "cs", "c#" -> SyntaxLanguage.CSHARP
    "rust", "rs" -> SyntaxLanguage.RUST
    "dart" -> SyntaxLanguage.DART
    "ruby", "rb" -> SyntaxLanguage.RUBY
    "swift" -> SyntaxLanguage.SWIFT
    "php" -> SyntaxLanguage.PHP
    "perl" -> SyntaxLanguage.PERL
    "coffeescript" -> SyntaxLanguage.COFFEESCRIPT
    else -> null
}

/** GitHub 同款亮 / 暗配色（keyword 红、string 蓝、literal 橙紫、comment 灰），和社区的 GitHub 风格对得上。 */
internal fun codeTheme(dark: Boolean) = if (dark) SyntaxTheme(
    key = "dzhz-dark",
    code = 0xE6EDF3, keyword = 0xFF7B72, string = 0xA5D6FF, literal = 0x79C0FF,
    comment = 0x8B949E, metadata = 0xD2A8FF, multilineComment = 0x8B949E,
    punctuation = 0xE6EDF3, mark = 0xE6EDF3,
) else SyntaxTheme(
    key = "dzhz-light",
    code = 0x1F2328, keyword = 0xCF222E, string = 0x0A3069, literal = 0x953800,
    comment = 0x6E7781, metadata = 0x8250DF, multilineComment = 0x6E7781,
    punctuation = 0x1F2328, mark = 0x1F2328,
)

/** 库给的是不带 alpha 的 RGB，补上不透明。 */
private fun argb(rgb: Int): Color = Color(0xFF000000L or (rgb.toLong() and 0xFFFFFF))

/**
 * 代码染成 [AnnotatedString]；语言不认识或解析器出意外时原样返回，绝不比不染色更差。
 * BoldHighlight（强调）对帖子里的代码没有额外信息量，忽略。
 */
internal fun highlightCode(code: String, language: SyntaxLanguage?, theme: SyntaxTheme): AnnotatedString {
    if (language == null || code.isEmpty()) return AnnotatedString(code)
    return runCatching {
        val items = Highlights.Builder().code(code).language(language).theme(theme).build().getHighlights()
        buildAnnotatedString {
            append(code)
            for (item in items) {
                if (item !is ColorHighlight) continue
                val from = item.location.start.coerceIn(0, code.length)
                val to = item.location.end.coerceIn(from, code.length)
                if (to > from) addStyle(SpanStyle(color = argb(item.rgb)), from, to)
            }
        }
    }.getOrDefault(AnnotatedString(code))
}
