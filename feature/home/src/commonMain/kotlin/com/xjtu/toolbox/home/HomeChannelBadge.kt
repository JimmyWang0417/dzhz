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
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import top.yukonga.miuix.kmp.basic.Text

/**
 * 首页副标题「第 N 周」后面那颗版本 Badge（#723）：Beta 琥珀 `#EAB308` / Dev 紫 `#8B5CF6`，
 * 版本号带渠道后缀（`-dev.N` / `-beta.N`）时只写版本号，本地 debug 包没有后缀才补上频道名；点击由宿主弹短提示。
 */
@Composable
fun HomeChannelBadgePill(badge: HomeChannelBadge, onClick: () -> Unit, modifier: Modifier = Modifier) {
    val beta = badge.channel == "Beta"
    Box(
        modifier = modifier
            .clip(RoundedCornerShape(50))
            .background(if (beta) Color(0xFFEAB308) else Color(0xFF8B5CF6))
            .clickable(onClick = onClick)
            .padding(horizontal = 6.dp, vertical = 2.dp),
    ) {
        Text(
            if ('-' in badge.version) "v${badge.version}" else "${badge.channel} - v${badge.version}",
            fontSize = 10.sp,
            lineHeight = 12.sp,
            maxLines = 1,
            color = if (beta) Color(0xFF422006) else Color(0xFFFFFFFF),
        )
    }
}
