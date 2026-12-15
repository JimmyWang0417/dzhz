package com.xjtu.toolbox.desktop.venue

import androidx.compose.runtime.Composable
import com.xjtu.toolbox.venue.CaptchaData
import com.xjtu.toolbox.venue.SlideCaptchaHost
import com.xjtu.toolbox.venue.SliderResult
import com.xjtu.toolbox.venue.TrackPoint
import com.xjtu.toolbox.venue.VenueSlideCaptchaHost
import com.xjtu.toolbox.venue.encodeSlideResult

/** 场馆滑块验证码的桌面宿主：三端共用 `feature/campus` 的 [VenueSlideCaptchaHost]，这里只是桌面的入口名。 */
object DesktopSlideCaptchaHost : SlideCaptchaHost {
    @Composable
    override fun CaptchaView(data: CaptchaData, onSolved: (SliderResult) -> Unit) =
        VenueSlideCaptchaHost.CaptchaView(data, onSolved)
}

/** 见 [encodeSlideResult]（桌面测试沿用这个名字）。 */
internal fun encodeDesktopSlideResult(
    serverSliderHeight: Int,
    offsetXPx: Float,
    cumulativeYPx: Float,
    displayWidthPx: Float,
    dragStartTime: Long,
    dragEndTime: Long,
    trackPoints: List<TrackPoint>,
): SliderResult = encodeSlideResult(
    serverSliderHeight, offsetXPx, cumulativeYPx, displayWidthPx, dragStartTime, dragEndTime, trackPoints,
)
