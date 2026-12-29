package com.xjtu.toolbox.home

import io.github.dzhz.ui.input.appCombinedClickable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.ui.draw.clip
import io.github.dzhz.ui.controls.Tag
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import com.xjtu.toolbox.home.l10n.HomeStrings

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
) {
    val (core, build) = splitChannelVersion(badge.version)
    val text = badge.label ?: if (compact) badge.channel else "${badge.channel} $core" + if (build != null) " · $build" else ""
    // 正式版没有徽章，画出来的都是测试渠道
    Tag(text, if (onClick == null) modifier else modifier.clip(CircleShape).appCombinedClickable(onClick = onClick))
}

/** `6.6.6-dev.19` → (`6.6.6`, `19`)；`-dev.local` 的序号写「本地」；没有渠道后缀 → (原样, null)。 */
internal fun splitChannelVersion(version: String): Pair<String, String?> {
    val dash = version.indexOf('-')
    if (dash < 0) return version to null
    val core = version.substring(0, dash)
    val build = version.substring(dash + 1).substringAfterLast('.', "").ifEmpty { null }
    return core to if (build == "local") HomeStrings.current.channelLocal else build
}
