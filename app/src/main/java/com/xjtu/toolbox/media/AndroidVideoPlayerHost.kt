package com.xjtu.toolbox.media

import androidx.compose.runtime.Composable

/** 视频播放在 Android 侧的填法 —— `:feature:lms` 的 [VideoPlayerHost] 实现。 */
object AndroidVideoPlayerHost : VideoPlayerHost {

    @Composable
    override fun Play(request: VideoPlayRequest, onClose: () -> Unit) {
        DirectVideoPlayerScreen(request, onBack = onClose)
    }
}
