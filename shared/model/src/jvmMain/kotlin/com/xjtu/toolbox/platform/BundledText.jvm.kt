package com.xjtu.toolbox.platform

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

private object BundledContent

/** 从类路径读。 */
actual suspend fun readBundledText(name: String): String = withContext(Dispatchers.IO) {
    val path = "$BUNDLED_CONTENT_DIR/$name"
    checkNotNull(BundledContent::class.java.classLoader?.getResourceAsStream(path)) { "安装包里没有 $path" }
        .use { it.readBytes().decodeToString() }
}
