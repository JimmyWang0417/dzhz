package com.xjtu.toolbox.settings

import com.xjtu.toolbox.platform.BUNDLED_CONTENT_DIR
import com.xjtu.toolbox.platform.readRawFileText

internal actual fun loadBundledChangelogText(): String? =
    runCatching { readRawFileText(BUNDLED_CONTENT_DIR, "changelog.json") }.getOrNull()
