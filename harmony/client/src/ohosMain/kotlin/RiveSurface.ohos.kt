package com.xjtu.toolbox.harmony

import com.xjtu.toolbox.agent.PidaiRigHost
import com.xjtu.toolbox.agent.bot.cast.Kitten
import com.xjtu.toolbox.agent.bot.cast.Sleepy
import com.xjtu.toolbox.agent.bot.cast.Whale
import com.xjtu.toolbox.agent.rive.RivePidaiRigRenderer
import com.xjtu.toolbox.platform.readRawFileBytes
import io.github.dzhz.ui.platform.decodeImageFull
import io.github.dzhz.ui.rive.OhosRiveHost
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.IO
import kotlinx.coroutines.withContext

/** Active Rive host for the current HarmonyOS ArkUI controller. */
internal var ohosRiveHost: OhosRiveHost? = null
    private set

internal fun installOhosPidaiRive() {
    ohosRiveHost?.detach()
    val host = OhosRiveHost(1, Host::newSignalId, Host::post)
    ohosRiveHost = host
    PidaiRigHost.renderers = mapOf(
        Whale.id to ohosRig(host, "pidai_whale"),
        Kitten.id to ohosRig(host, "pidai_cat"),
        Sleepy.id to ohosRig(host, "pidai_sleepy"),
    )
}

internal fun detachOhosPidaiRive() {
    ohosRiveHost?.detach()
    ohosRiveHost = null
}

private fun ohosRig(host: OhosRiveHost, name: String): RivePidaiRigRenderer = RivePidaiRigRenderer(
    source = host.transparentSource("rive/$name.riv"),
    loadStill = { withContext(Dispatchers.IO) { readRawFileBytes("rive/$name.webp")?.let(::decodeImageFull) } },
)
