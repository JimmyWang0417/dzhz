package com.xjtu.toolbox.l10n

/**
 * 可延迟按当前语言求值的文案载体：
 * 适用于 ViewModel / Model / Error 等非 Compose 层，向 UI 层传递会随语言切换自动更新的文案。
 */
sealed interface UiText {
    fun resolve(language: ResolvedLanguage = AppLocale.current): String

    data class Raw(val text: String) : UiText {
        override fun resolve(language: ResolvedLanguage): String = text
    }

    data class Dynamic(val resolver: (ResolvedLanguage) -> String) : UiText {
        override fun resolve(language: ResolvedLanguage): String = resolver(language)
    }

    companion object {
        fun raw(text: String): UiText = Raw(text)
        fun dynamic(resolver: (ResolvedLanguage) -> String): UiText = Dynamic(resolver)
    }
}
