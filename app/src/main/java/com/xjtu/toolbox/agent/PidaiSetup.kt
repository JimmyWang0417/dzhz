package com.xjtu.toolbox.agent

import android.content.Context
import app.rive.RiveFileSource
import com.xjtu.toolbox.R
import com.xjtu.toolbox.agent.bot.cast.Kitten
import com.xjtu.toolbox.agent.bot.cast.Sleepy
import com.xjtu.toolbox.agent.bot.cast.Whale
import com.xjtu.toolbox.agent.rive.PidaiRiveRenderer
import java.io.File

/** 首帧前读入小岱的形象，并登记骨骼角色的画法。幂等。 */
fun installPidai(context: Context) {
    PidaiAppearanceHost.load()
    // 只是登记画法，运行时等真画到她才加载；32 位系统上没有运行时，显示静态图
    val resources = context.applicationContext.resources
    PidaiRigHost.renderers = mapOf(
        Whale.id to PidaiRiveRenderer(RiveFileSource.RawRes(R.raw.pidai_whale, resources), R.drawable.pidai_whale),
        Kitten.id to PidaiRiveRenderer(RiveFileSource.RawRes(R.raw.pidai_cat, resources), R.drawable.pidai_cat),
        Sleepy.id to PidaiRiveRenderer(RiveFileSource.RawRes(R.raw.pidai_sleepy, resources), R.drawable.pidai_sleepy),
    )
    // 已下线的外部皮肤包留下的文件
    File(context.filesDir, "pidai_skins").takeIf { it.exists() }?.deleteRecursively()
}
