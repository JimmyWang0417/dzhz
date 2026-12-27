package com.xjtu.toolbox.l10n

/**
 * 可查询「待定译文（TBD，文案以 `(?)` 结尾）」数量的字符串表。
 * `toolbox.kmp.l10n` 生成的 `*Strings` 对象都实现它，统计在构建期算好，运行期零反射。
 */
interface L10nTbdSource {
    /** [language] 下生效文案里带 TBD 标记的条目数。 */
    fun tbdCount(language: ResolvedLanguage): Int

    fun hasTbd(language: ResolvedLanguage): Boolean = tbdCount(language) > 0
}

/** 汇总多个 l10n 模块的 TBD 状态，供首页「翻译协作」横幅判断是否展示。 */
object TranslationStatus {
    /** 翻译协作讨论页；日后迁到 Crowdin 只改这一处。 */
    const val CONTRIBUTION_URL = "https://github.com/xjtu-dzhz/dzhz/discussions/1287"

    fun tbdCount(language: ResolvedLanguage, sources: Iterable<L10nTbdSource>): Int =
        sources.sumOf { it.tbdCount(language) }

    fun tbdCount(language: ResolvedLanguage, vararg sources: L10nTbdSource): Int =
        tbdCount(language, sources.asIterable())

    fun hasTbd(language: ResolvedLanguage, sources: Iterable<L10nTbdSource>): Boolean =
        sources.any { it.hasTbd(language) }

    fun hasTbd(language: ResolvedLanguage, vararg sources: L10nTbdSource): Boolean =
        hasTbd(language, sources.asIterable())
}
