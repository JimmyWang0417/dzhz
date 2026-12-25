package com.xjtu.toolbox.settings

internal actual fun loadBundledChangelogText(): String? = runCatching {
    ChangelogSource::class.java.classLoader?.getResourceAsStream("content/changelog.json")
        ?.use { it.readBytes().decodeToString() }
}.getOrNull()

/** 随包带上的 `content/changelog.json` 解析出的更新日志；资源缺失或解析不出时为空表（设置页那一行就不画）。 */
fun bundledChangelog(): List<ChangelogEntry> = loadBundledChangelogText()?.let(ChangelogSource::parse).orEmpty()
