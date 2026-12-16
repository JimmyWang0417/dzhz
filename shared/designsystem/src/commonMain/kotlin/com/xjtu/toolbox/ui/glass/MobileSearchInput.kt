package com.xjtu.toolbox.ui.glass

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Search
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlin.math.roundToInt
import top.yukonga.miuix.kmp.basic.Icon
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.theme.MiuixTheme

@Composable
fun MobileSearchInput(
    query: String,
    onQueryChange: (String) -> Unit,
    onSearch: () -> Unit,
    placeholder: String,
    fullWidth: Float,
    requester: FocusRequester = remember { FocusRequester() },
    enabled: Boolean = true,
    active: Boolean = true,
    progress: Float = 1f,
    rtl: Boolean = LocalLayoutDirection.current == LayoutDirection.Rtl,
    focusPending: Boolean = true,
    onFocused: () -> Unit = {},
    textStyle: TextStyle = MiuixTheme.textStyles.body1.copy(color = MiuixTheme.colorScheme.onSurface, fontSize = 15.sp),
    cursorColor: Color = MiuixTheme.colorScheme.primary,
    searchIcon: @Composable () -> Unit = { Icon(Icons.Default.Search, null, Modifier.size(20.dp)) },
    hint: @Composable () -> Unit = {
        Text(placeholder, color = MiuixTheme.colorScheme.onSurface.copy(alpha = 0.6f),
            fontSize = 15.sp, maxLines = 1, softWrap = false, overflow = TextOverflow.Ellipsis)
    },
    trailingIcon: @Composable () -> Unit = {},
) {
    val keyboard = LocalSoftwareKeyboardController.current
    // 与输入节点同批组合，确保自定义动作的分阶段测量不会早于焦点节点请求焦点。
    LaunchedEffect(focusPending, enabled, active) {
        if (focusPending && enabled && active) {
            if (requester.requestFocus()) keyboard?.show()
            onFocused()
        }
    }
    // 最终宽度排版，当前宽度裁剪；满幅输入节点阻止融合重叠区穿透到下层按钮。
    Layout(content = {
        BasicTextField(value = query, onValueChange = onQueryChange,
            modifier = Modifier.fillMaxSize().focusRequester(requester)
                .semantics { contentDescription = placeholder }
                .then(if (!active) Modifier.clearAndSetSemantics {} else Modifier),
            enabled = enabled && active, singleLine = true,
            textStyle = textStyle,
            cursorBrush = SolidColor(cursorColor),
            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
            keyboardActions = KeyboardActions(onSearch = { onSearch() }),
            decorationBox = { input ->
                Row(Modifier.fillMaxSize(), verticalAlignment = Alignment.CenterVertically) {
                    Box(Modifier.padding(start = 2.dp).size(36.dp), contentAlignment = Alignment.Center) {
                        searchIcon()
                    }
                    Box(Modifier.weight(1f).graphicsLayer { alpha = progress.coerceIn(0f, 1f) },
                        contentAlignment = Alignment.CenterStart) {
                        if (query.isEmpty()) hint()
                        input()
                    }
                    Box(Modifier.graphicsLayer { alpha = progress.coerceIn(0f, 1f) }) { trailingIcon() }
                }
            })
    }) { measurables, constraints ->
        val child = measurables.single().measure(Constraints.fixed(fullWidth.roundToInt(), constraints.maxHeight))
        layout(constraints.maxWidth, constraints.maxHeight) {
            child.place(if (rtl) constraints.maxWidth - child.width else 0, 0)
        }
    }
}
