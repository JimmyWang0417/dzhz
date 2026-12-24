package com.xjtu.toolbox.termreport

private object ReportAssets

internal actual fun reportAsset(name: String): String {
    val path = "termreport/$name"
    return checkNotNull(ReportAssets::class.java.classLoader?.getResourceAsStream(path)) { "安装包里没有 $path" }
        .use { it.readBytes().decodeToString() }
}
