package com.xjtu.toolbox.ios

import com.xjtu.toolbox.feedback.FeedbackApi
import com.xjtu.toolbox.game.board.LeaderboardApi
import kotlinx.cinterop.alloc
import kotlinx.cinterop.memScoped
import kotlinx.cinterop.ptr
import kotlinx.cinterop.toKString
import platform.UIKit.UIDevice
import platform.posix.uname
import platform.posix.utsname

/** 反馈、排行榜的地址和社区图片的加载方式。启动时在主线程调一次，早于第一帧。 */
internal fun installIosServices() {
    installIosImages()
    LeaderboardApi.install(LeaderboardApi.DEFAULT_BASE_URL)
    val device = UIDevice.currentDevice
    FeedbackApi.config = FeedbackApi.Config(
        versionLabel = "$IOS_VERSION (ios)",
        deviceLabel = machineName().ifBlank { device.model },
        osLabel = "${device.systemName} ${device.systemVersion}",
    )
}

/** 机型代号，如 iPhone16,2：同一款手机都一样，不能用来认人。不读手机名称，那里面常有人名。 */
private fun machineName(): String = memScoped {
    val info = alloc<utsname>()
    if (uname(info.ptr) == 0) info.machine.toKString() else ""
}
