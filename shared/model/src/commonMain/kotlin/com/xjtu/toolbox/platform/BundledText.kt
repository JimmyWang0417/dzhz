package com.xjtu.toolbox.platform

/**
 * 读一份随包带的 UTF-8 文本，[name] 是 `:shared:model` 的 `resources/content/` 下的文件名，如 `campus-guide.md`。
 * 文件怎么进各端的包见 `docs/bundled-content.md`。包里没有或取不到就抛异常；网页要现下载，所以是挂起函数。
 */
expect suspend fun readBundledText(name: String): String

/** 各端包里放这些文件的目录名。 */
internal const val BUNDLED_CONTENT_DIR = "content"
