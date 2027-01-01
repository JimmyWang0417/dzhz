package com.xjtu.toolbox.agent.rive

import android.content.res.Resources
import androidx.annotation.DrawableRes
import androidx.annotation.RawRes
import androidx.compose.foundation.Image
import androidx.compose.ui.res.painterResource
import app.rive.RiveFileSource
import com.xjtu.toolbox.agent.PidaiRigRenderer
import io.github.dzhz.ui.rive.androidRiveSource

/** 用 compose-dzhz-ui 内置的 rive-android 画小岱。属性契约见 [com.xjtu.toolbox.agent.PidaiRigContract]。 */
fun pidaiRiveRenderer(
    @RawRes rawRes: Int,
    resources: Resources,
    @DrawableRes still: Int,
): PidaiRigRenderer = RivePidaiRigRenderer(
    source = androidRiveSource(RiveFileSource.RawRes(rawRes, resources)),
    still = { modifier -> Image(painterResource(still), contentDescription = null, modifier = modifier) },
)
