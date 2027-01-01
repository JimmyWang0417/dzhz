package com.xjtu.toolbox.l10n

private var system = ResolvedLanguage.ZH_CN

internal fun updateSystemLanguage(tag: String) {
    val resolved = ResolvedLanguage.fromLanguageTag(tag)
    if (resolved == system) return
    system = resolved
    AppLocale.notifySystemLocaleChanged()
}

actual fun systemLanguage(): ResolvedLanguage = system

// AppLocale persists the in-app selection. Leave the device language unchanged.
actual fun syncPlatformLanguage(language: AppLanguage) = Unit
