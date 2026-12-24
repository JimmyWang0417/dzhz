package com.xjtu.toolbox.ui.components

import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import top.yukonga.miuix.kmp.basic.Icon
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.theme.MiuixTheme

/**
 * 嵌在标题行、列表底、卡片里的次要动作。
 *
 * miuix 的 [top.yukonga.miuix.kmp.basic.TextButton] 默认是一块 `secondaryVariant` 灰胶囊
 * （最小约 58×46、圆角 16）。放在「最近交易 / 全部」这种标题旁边，或紧贴一行说明，
 * 会像一块没设计过的砖。这里只留主色文字，需要时带一个小箭头；点按区域靠内边距撑开，不画底。
 *
 * 整页唯一的主操作仍用 `Button` + `buttonColorsPrimary()`。和主按钮并排的次要按钮用
 * [appTonalTextButtonColors]，不要退回默认灰胶囊。完整约定见 `docs/ui-guidelines.md` 的「按钮」。
 *
 * @param contentPadding 点按区域。紧挨标题的用默认的 [TextLinkDefaults.InlinePadding]；自己占一块地方的
 *   （重试、显示更多、翻页）用 [TextLinkDefaults.TouchPadding]，点按范围不小于 miuix 的 TextButton。
 */
@Composable
fun TextLink(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    chevron: Boolean = false,
    color: Color = MiuixTheme.colorScheme.primary,
    contentPadding: PaddingValues = TextLinkDefaults.InlinePadding,
) {
    val tint = if (enabled) color else color.copy(alpha = 0.38f)
    Row(
        modifier
            .clip(RoundedCornerShape(TextLinkDefaults.CornerRadius))
            .clickable(enabled = enabled, role = Role.Button, onClick = onClick)
            .padding(contentPadding),
        // 外面给了宽度（撑满一行、平分一行）时文字居中
        horizontalArrangement = Arrangement.Center,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text,
            style = MiuixTheme.textStyles.body2,
            color = tint,
            fontWeight = FontWeight.Medium,
        )
        if (chevron) {
            Spacer(Modifier.width(1.dp))
            Icon(
                Icons.AutoMirrored.Filled.KeyboardArrowRight,
                contentDescription = null,
                tint = tint,
                modifier = Modifier.size(16.dp),
            )
        }
    }
}

object TextLinkDefaults {
    val CornerRadius = 10.dp

    /** 嵌在标题行里：贴着标题，不把行撑高。 */
    val InlinePadding = PaddingValues(horizontal = 10.dp, vertical = 8.dp)

    /**
     * 单独放的文字按钮。字比 TextButton 小，差的那点由内边距补回来（`TextLinkSizeTest` 量过）。
     * 差的是字，所以跟着字号放大。只够补四个字以内的，更长的再加 `fillMaxWidth()`。
     */
    val TouchPadding: PaddingValues
        @Composable get() = with(LocalDensity.current) {
            PaddingValues(horizontal = 16.dp + 8.sp.toDp(), vertical = 13.dp + 3.sp.toDp())
        }
}
