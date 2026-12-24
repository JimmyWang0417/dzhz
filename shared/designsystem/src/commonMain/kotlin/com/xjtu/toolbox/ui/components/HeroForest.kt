package com.xjtu.toolbox.ui.components

import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier

/**
 * 首页头卡的「森林」背景：useplanes 登录页左侧那张拉丝绿地原图，满幅裁切、始终彩色。
 * 不做任何交互置灰，也不开放颜色或其他定制。
 */
@Composable
expect fun HeroForestBackground(modifier: Modifier = Modifier)
