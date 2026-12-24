package com.xjtu.toolbox.termreport

private object ReportAssets

/**
 * 读手账的样式和脚本，在 `:data` 的 `resources/termreport/`。它们会原样拼进页面，导出的仍是单个 HTML，
 * 所以里面不能用外链，也不能出现 `</style>`、`</script>`。
 */
internal fun reportAsset(name: String): String {
    val path = "termreport/$name"
    return checkNotNull(ReportAssets::class.java.classLoader?.getResourceAsStream(path)) { "安装包里没有 $path" }
        .use { it.readBytes().decodeToString() }
}
