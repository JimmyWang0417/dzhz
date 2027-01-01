package com.xjtu.toolbox.agent.rive

import com.xjtu.toolbox.agent.PidaiRigHost
import com.xjtu.toolbox.agent.bot.cast.Kitten
import com.xjtu.toolbox.agent.bot.cast.Sleepy
import com.xjtu.toolbox.agent.bot.cast.Whale
import io.github.dzhz.ui.platform.decodeImageFull
import io.github.dzhz.ui.rive.desktopRiveSource
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** 登记桌面上骨骼角色的画法。运行时和素材等真画到她才加载。 */
fun installPidaiRive() {
    PidaiRigHost.renderers = mapOf(
        Whale.id to desktopRig("pidai_whale"),
        Kitten.id to desktopRig("pidai_cat"),
        Sleepy.id to desktopRig("pidai_sleepy"),
    )
}

private fun desktopRig(name: String): RivePidaiRigRenderer = RivePidaiRigRenderer(
    source = desktopRiveSource { readRes("raw/$name.riv") },
    loadStill = { withContext(Dispatchers.IO) { decodeImageFull(readRes("drawable-nodpi/$name.webp")) } },
)

private object DesktopRiveResources

internal fun readRes(path: String): ByteArray =
    checkNotNull(DesktopRiveResources::class.java.classLoader.getResourceAsStream(path)) {
        "Missing Rive resource in package: $path"
    }.use { it.readBytes() }
