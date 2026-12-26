package com.xjtu.toolbox.l10n

import java.util.Locale

/** Android 宿主可在启动时挂接 Per-App Language（LocaleManager / AppCompatDelegate）同步逻辑。 */
object AndroidLocaleBridge {
    @Volatile
    var onLanguageChanged: ((AppLanguage) -> Unit)? = null
}

actual fun systemLanguage(): ResolvedLanguage =
    ResolvedLanguage.fromLanguageTag(Locale.getDefault().toLanguageTag())

actual fun syncPlatformLanguage(language: AppLanguage) {
    AndroidLocaleBridge.onLanguageChanged?.invoke(language)
}
