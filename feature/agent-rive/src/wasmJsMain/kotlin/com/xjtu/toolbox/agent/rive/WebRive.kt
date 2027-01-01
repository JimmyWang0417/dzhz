@file:OptIn(kotlin.js.ExperimentalWasmJsInterop::class)

package com.xjtu.toolbox.agent.rive

import com.xjtu.toolbox.agent.PidaiRigHost
import com.xjtu.toolbox.agent.bot.cast.Kitten
import com.xjtu.toolbox.agent.bot.cast.Sleepy
import com.xjtu.toolbox.agent.bot.cast.Whale
import io.github.dzhz.ui.platform.decodeImageFull
import io.github.dzhz.ui.rive.webRiveSource
import kotlinx.coroutines.await
import org.khronos.webgl.Int8Array
import org.khronos.webgl.toByteArray
import kotlin.js.Promise

/** 登记网页上骨骼角色的画法。运行时和素材等真画到她才下载，都从本站取。 */
fun installPidaiRive() {
    PidaiRigHost.renderers = mapOf(
        Whale.id to webRig("pidai_whale"),
        Kitten.id to webRig("pidai_cat"),
        Sleepy.id to webRig("pidai_sleepy"),
    )
}

private fun webRig(name: String): RivePidaiRigRenderer = RivePidaiRigRenderer(
    source = webRiveSource("pidai/$name.riv"),
    loadStill = { decodeImageFull(fetchBytes("pidai/$name.webp").await<Int8Array>().toByteArray()) },
)

@JsFun(
    """(url) => fetch(url).then((response) => {
  if (!response.ok) throw new Error(url + ' HTTP ' + response.status);
  return response.arrayBuffer();
}).then((buffer) => new Int8Array(buffer))""",
)
private external fun fetchBytes(url: String): Promise<Int8Array>
