@file:OptIn(kotlin.js.ExperimentalWasmJsInterop::class)

package com.xjtu.toolbox.platform

import kotlinx.coroutines.await
import kotlin.js.Promise

/** 从站点的 `content/` 下载，文件由 `:web` 拷进去。 */
actual suspend fun readBundledText(name: String): String =
    fetchText("$BUNDLED_CONTENT_DIR/$name").await<JsString>().toString()

@JsFun(
    """(url) => fetch(url).then((response) => {
  if (!response.ok) throw new Error(url + ' HTTP ' + response.status);
  return response.text();
})""",
)
private external fun fetchText(url: String): Promise<JsString>
