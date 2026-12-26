package com.xjtu.toolbox.l10n

import platform.Foundation.NSLocale
import platform.Foundation.preferredLanguages

actual fun systemLanguage(): ResolvedLanguage {
    val first = NSLocale.preferredLanguages.firstOrNull() as? String
    return ResolvedLanguage.fromLanguageTag(first)
}

actual fun syncPlatformLanguage(language: AppLanguage) = Unit
