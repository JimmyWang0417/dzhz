@file:OptIn(ExperimentalForeignApi::class)

package com.xjtu.toolbox.platform

import kotlinx.cinterop.ExperimentalForeignApi
import platform.Foundation.NSBundle
import platform.Foundation.NSString
import platform.Foundation.NSUTF8StringEncoding
import platform.Foundation.stringWithContentsOfFile

/** 从 App 包里的 `content/` 读，目录由 `iosApp/project.yml` 带进去。 */
actual suspend fun readBundledText(name: String): String {
    val path = "$BUNDLED_CONTENT_DIR/$name"
    val text = NSString.stringWithContentsOfFile("${NSBundle.mainBundle.resourcePath}/$path", NSUTF8StringEncoding, null)
    return checkNotNull(text) { "安装包里没有 $path" }
}
