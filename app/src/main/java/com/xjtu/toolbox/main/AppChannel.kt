package com.xjtu.toolbox.main

import com.xjtu.toolbox.BuildConfig
import com.xjtu.toolbox.settings.BuildNotices
import com.xjtu.toolbox.update.PrBuild

internal val buildNotices = BuildNotices(PrBuild.current?.number, BuildConfig.IS_DEV_APP)

/**
 * 当前包的发布频道（#723）：Beta（CI 的 `-beta.N` 后缀）/ Dev（debug 包，或 `-dev.N` / `-dev.local` 后缀）；
 * PR 测试包为 PR（#1128）；正式 stable 包为 null。
 */
val appChannel: String? = when {
    PrBuild.current != null -> "PR"
    BuildConfig.VERSION_NAME.contains("-beta") -> "Beta"
    BuildConfig.VERSION_NAME.contains("-dev") || BuildConfig.DEBUG -> "Dev"
    else -> null
}
