package com.xjtu.toolbox.termreport

import com.xjtu.toolbox.data.l10n.DataStrings

private object ReportAssets

internal actual fun reportAsset(name: String): String {
    val path = "termreport/$name"
    return checkNotNull(ReportAssets::class.java.classLoader?.getResourceAsStream(path)) { DataStrings.current.assetMissingInPackage(path) }
        .use { it.readBytes().decodeToString() }
}
