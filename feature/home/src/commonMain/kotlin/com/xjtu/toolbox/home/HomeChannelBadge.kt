package com.xjtu.toolbox.home

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.xjtu.toolbox.ui.theme.LocalIsDarkTheme
import top.yukonga.miuix.kmp.basic.Text

/** 发布版本名决定频道，Android 本地调试包另传 debug。Beta 优先于调试标记。 */
fun homeChannel(versionName: String, debug: Boolean = false): String? = when {
    versionName.contains("-beta") -> "Beta"
    versionName.contains("-dev") || debug -> "Dev"
    else -> null
}

/**
 * 首页副标题「第 N 周」后面那颗版本 Badge（#723）：Beta 琥珀、Dev 紫、PR 测试包蓝，浅底同色字，不抢头卡。
 * 文案拆成「渠道 版本 · 序号」：`6.6.6-dev.19` 写成「Dev 6.6.6 · 19」，本地包（`-dev.local`）写「本地」，
 * 没有渠道后缀的（本地 debug）只写「渠道 版本」；
 * 给了 [HomeChannelBadge.label] 就原样显示。点击由宿主处理（弹短提示，PR 测试包打开 PR 页面）。
 * 高度和 12sp 的日期文字一样（16dp），放进同一行时由调用方垂直居中。
 */
@Composable
fun HomeChannelBadgePill(
    badge: HomeChannelBadge,
    /** null = 只看不点。 */
    onClick: (() -> Unit)?,
    modifier: Modifier = Modifier,
    /** 只写渠道名：首页那一行还要放周次和网络，写不下版本号。 */
    compact: Boolean = false,
    dark: Boolean = LocalIsDarkTheme.current,
) {
    val beta = badge.channel == "Beta"
    val pr = badge.channel == "PR"
    val tint = when {
        pr && dark -> Color(0xFF93C5FD)
        pr -> Color(0xFF1D4ED8)
        beta && dark -> Color(0xFFFACC15)
        beta -> Color(0xFFA16207)
        dark -> Color(0xFFC4B5FD)
        else -> Color(0xFF7C3AED)
    }
    val (core, build) = splitChannelVersion(badge.version)
    Box(
        modifier = modifier
            .clip(RoundedCornerShape(50))
            .background(if (pr && !dark) Color(0xFFDBEAFE) else tint.copy(alpha = if (dark) 0.20f else 0.13f))
            .then(if (onClick != null) Modifier.clickable(onClick = onClick) else Modifier)
            .padding(horizontal = 7.dp, vertical = 1.dp),
    ) {
        Text(
            if (badge.label != null) AnnotatedString(badge.label) else buildAnnotatedString {
                withStyle(SpanStyle(fontWeight = FontWeight.Bold)) { append(badge.channel) }
                if (!compact) {
                    append(" ")
                    append(core)
                    if (build != null) append(" · $build")
                }
            },
            fontSize = 10.sp,
            lineHeight = 14.sp,
            fontWeight = FontWeight.Medium,
            maxLines = 1,
            color = tint,
        )
    }
}

/** `6.6.6-dev.19` → (`6.6.6`, `19`)；`-dev.local` 的序号写「本地」；没有渠道后缀 → (原样, null)。 */
internal fun splitChannelVersion(version: String): Pair<String, String?> {
    val dash = version.indexOf('-')
    if (dash < 0) return version to null
    val core = version.substring(0, dash)
    val build = version.substring(dash + 1).substringAfterLast('.', "").ifEmpty { null }
    return core to if (build == "local") "本地" else build
}
