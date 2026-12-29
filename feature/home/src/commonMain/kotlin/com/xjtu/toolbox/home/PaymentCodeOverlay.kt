package com.xjtu.toolbox.home

import io.github.dzhz.ui.controls.Text
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.key
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.xjtu.toolbox.home.l10n.HomeStrings
import com.xjtu.toolbox.platform.qrCodeModules
import com.xjtu.toolbox.ui.components.CodeMatrixView
import io.github.dzhz.ui.page.LocalPageVisible
import com.xjtu.toolbox.ui.rememberCampusNow
import io.github.dzhz.ui.theme.CompactTypography
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import androidx.compose.runtime.getValue

/**
 * 付款码大卡上的二维码。
 *
 * 只在「用餐时段 + 这一页可见」时去取码（[isMealPaymentTime]，见 `PaymentCodeTime.kt`），取到就
 * 整块盖成二维码并每 30 秒自动刷新；取不到 / 不在时段就什么都不画，底下的大卡内容照旧——所以
 * 绝大多数时候它只花一次「现在是不是饭点」的判断，不发任何请求。
 */
@Composable
internal fun PaymentCodeOverlay(
    fetch: suspend () -> String?,
    radius: Dp,
    /** 编辑态为 false：不再刷新，码留着。 */
    active: Boolean,
    /** 淡掉了几成（绘制阶段读）：编辑态里看到的是底下的普通卡面。 */
    fade: () -> Float,
) {
    val now = rememberCampusNow()
    val mealTime = isMealPaymentTime(now.time)
    val visible = LocalPageVisible.current.value && active
    // 页面被盖住只停刷新、不清码：否则点开别的卡片时这块会瞬间缩回普通大卡，回来还要等一次取码
    // [fetch] 按账号换（见 HomeCardGroupScreen）：换了账号立刻不画上一个人的码，不等新码取到
    val code by androidx.compose.runtime.key(fetch) {
        produceState<String?>(null, mealTime, visible) {
            if (!mealTime) value = null
            while (mealTime && visible) {
                value = try {
                    fetch()
                } catch (e: CancellationException) {
                    throw e
                } catch (_: Exception) {
                    // 没登录 / 校园卡没登 / 网络抖一下都走这条：不画码，也不弹错
                    null
                }
                delay(PAYMENT_REFRESH_MS)
            }
        }
    }
    val matrix = remember(code, mealTime) { code?.takeIf { mealTime }?.let { qrCodeModules(it) } } ?: return
    Column(
        Modifier
            .fillMaxSize()
            .graphicsLayer { alpha = 1f - fade().coerceIn(0f, 1f) }
            .clip(RoundedCornerShape(radius))
            .background(Color.White)
            .padding(10.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Box(
            Modifier.weight(1f).aspectRatio(1f),
            contentAlignment = Alignment.Center,
        ) {
            CodeMatrixView(matrix = matrix, quietZoneModules = 1, modifier = Modifier.fillMaxSize())
        }
        Spacer(Modifier.height(4.dp))
        Text(
            HomeStrings.current.paymentCodeAutoRefresh,
            fontSize = CompactTypography.fontSize,
            lineHeight = CompactTypography.lineHeight,
            color = Color.Black.copy(alpha = 0.65f),
            maxLines = 1,
        )
    }
}

/** 付款码自动刷新的间隔（与原「小组件」那套一致）。 */
private const val PAYMENT_REFRESH_MS = 30_000L
