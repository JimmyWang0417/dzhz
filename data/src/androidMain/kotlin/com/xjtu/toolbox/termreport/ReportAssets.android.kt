package com.xjtu.toolbox.termreport

import com.xjtu.toolbox.data.l10n.DataStrings

private object ReportAssets

/**
 * 读手账的样式、脚本和随包快照（`project-story-snapshot.json`），在 `:data` 的 `resources/termreport/`。
 * 样式和脚本会原样拼进页面，导出的仍是单个 HTML，所以里面不能用外链，也不能出现 `</style>`、`</script>`。
 */
internal actual fun reportAsset(name: String): String {
    val path = "termreport/$name"
    return checkNotNull(ReportAssets::class.java.classLoader?.getResourceAsStream(path)) { DataStrings.current.assetMissingInPackage(path) }
        .use { it.readBytes().decodeToString() }
}
