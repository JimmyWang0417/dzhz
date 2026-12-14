package com.xjtu.toolbox.main

import com.xjtu.toolbox.BuildConfig

/**
 * 当前包的发布频道（#723）：Beta（CI 的 `-beta.N` 后缀）/ Dev（debug 包，或 `-dev.N` / `-dev.local` 后缀）；
 * 正式 stable 包为 null。
 */
val appChannel: String? = when {
    BuildConfig.VERSION_NAME.contains("-beta") -> "Beta"
    BuildConfig.VERSION_NAME.contains("-dev") || BuildConfig.DEBUG -> "Dev"
    else -> null
}
