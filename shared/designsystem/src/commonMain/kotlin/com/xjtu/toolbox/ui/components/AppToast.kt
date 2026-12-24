package com.xjtu.toolbox.ui.components

import androidx.compose.foundation.border
import com.xjtu.toolbox.ui.skin.LocalSkinTone
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.xjtu.toolbox.ui.theme.LocalIsDarkTheme
import kotlinx.coroutines.delay
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.theme.MiuixTheme

/**
 * 一句话提示（「该功能需要联网」这类）：不带操作、自己消失、不拦触摸。`showBriefMessage` 在各端都画成它。
 * 主界面和子页面用同一个，位置和进出动画都由 App 自己定——系统 Toast 的位置和动画跟着 ROM 走，
 * 挂在页面槽位里的 Snackbar 又会被底栏顶高。要带「撤销」按钮的仍用 Snackbar。
 */
@Stable
class AppToastState {
    /** 正在显示的那句；收起后保留文字，退场动画里还要画它。 */
    var message by mutableStateOf("")
        private set
    var visible by mutableStateOf(false)
        private set
    private var turn = 0

    /** 直接摆出来不收，给离屏渲染看样子用。 */
    internal fun preview(text: String) {
        message = text
        visible = true
    }

    /** 显示 [text]；上一句还在就直接换掉，不排队。 */
    suspend fun show(text: String, durationMs: Long = toastDurationMs(text)) {
        val mine = ++turn
        message = text
        visible = true
        try {
            delay(durationMs)
        } finally {
            // 被新的一句顶掉时不收：那一句接着显示
            if (turn == mine) visible = false
        }
    }
}

/** 一句话停多久：短的 2.2 秒，每多一个字加 60 毫秒，最多 5 秒——原来横条里的长提示也搬到这里来了。 */
internal fun toastDurationMs(text: String): Long = (2200L + (text.length - 14).coerceAtLeast(0) * 60L).coerceAtMost(5000L)

/**
 * 放在整个界面最上面一层（铺满、不接触摸）。
 * [bottomPadding]：提示底边离屏幕底边多高，主界面露着底栏时由外壳按底栏上沿给；不给就离导航条 96dp。
 */
@Composable
fun AppToastHost(state: AppToastState, modifier: Modifier = Modifier, bottomPadding: androidx.compose.ui.unit.Dp? = null) {
    val dark = LocalIsDarkTheme.current
    // 用着主题时浅色档的底换成主题的正文色（暖棕、墨绿之类），不再是一块纯黑
    val tone = LocalSkinTone.current?.takeIf { !dark }
    val placed = if (bottomPadding != null) modifier.fillMaxSize().padding(bottom = bottomPadding)
        else modifier.fillMaxSize().windowInsetsPadding(WindowInsets.navigationBars).padding(bottom = 96.dp)
    Box(
        placed.padding(start = 32.dp, end = 32.dp),
        contentAlignment = Alignment.BottomCenter,
    ) {
        AnimatedVisibility(
            visible = state.visible,
            // 从下方一小段浮上来；收的时候原路沉回去，比来时快
            enter = fadeIn(tween(180)) + slideInVertically(tween(220)) { it / 2 },
            exit = fadeOut(tween(140)) + slideOutVertically(tween(160)) { it / 2 },
        ) {
            Text(
                state.message,
                modifier = Modifier
                    .widthIn(max = 420.dp)
                    .clip(RoundedCornerShape(22.dp))
                    .background(if (dark) MiuixTheme.colorScheme.surfaceContainerHighest else tone?.ink?.copy(alpha = 0.92f) ?: Color(0xE61C1C1E))
                    // 深色页面上胶囊和底色很近，描一圈细边才看得出轮廓
                    .then(if (dark) Modifier.border(0.7.dp, MiuixTheme.colorScheme.onSurface.copy(alpha = 0.14f), RoundedCornerShape(22.dp)) else Modifier)
                    .padding(horizontal = 18.dp, vertical = 11.dp),
                color = if (dark) MiuixTheme.colorScheme.onSurface else Color.White,
                fontSize = 14.sp,
                textAlign = TextAlign.Center,
            )
        }
    }
}
