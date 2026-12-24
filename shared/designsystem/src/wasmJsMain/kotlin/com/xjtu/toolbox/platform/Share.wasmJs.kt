@file:OptIn(kotlin.js.ExperimentalWasmJsInterop::class)

package com.xjtu.toolbox.platform

internal actual suspend fun shareSkikoLink(title: String, url: String): ShareResult =
    if (webShare(title, url)) ShareResult.HANDED_OFF else ShareResult.COPY_LINK

@JsFun(
    """
(title, url) => {
  if (!navigator.share) return false;
  navigator.share({ title: title, url: url }).catch(() => {});
  return true;
}
""",
)
private external fun webShare(title: String, url: String): Boolean
