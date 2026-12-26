@file:OptIn(kotlin.js.ExperimentalWasmJsInterop::class)

package com.xjtu.toolbox.l10n

private fun readBrowserLanguage(): String =
    js("typeof navigator !== 'undefined' && navigator.language ? navigator.language : ''")

actual fun systemLanguage(): ResolvedLanguage =
    ResolvedLanguage.fromLanguageTag(readBrowserLanguage())

actual fun syncPlatformLanguage(language: AppLanguage) = Unit
