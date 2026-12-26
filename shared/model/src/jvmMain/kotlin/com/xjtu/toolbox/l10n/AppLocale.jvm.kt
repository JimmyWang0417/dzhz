package com.xjtu.toolbox.l10n

import java.util.Locale

actual fun systemLanguage(): ResolvedLanguage =
    ResolvedLanguage.fromLanguageTag(Locale.getDefault().toLanguageTag())

actual fun syncPlatformLanguage(language: AppLanguage) = Unit
