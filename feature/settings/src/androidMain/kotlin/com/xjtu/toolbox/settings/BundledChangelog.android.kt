package com.xjtu.toolbox.settings

internal actual fun loadBundledChangelogText(): String? = runCatching {
    ChangelogSource::class.java.classLoader?.getResourceAsStream("content/changelog.json")
        ?.use { it.readBytes().decodeToString() }
}.getOrNull()
