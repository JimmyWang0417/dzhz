package com.xjtu.toolbox.main

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Search
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.unit.dp
import com.xjtu.toolbox.ui.components.TextLink
import com.xjtu.toolbox.ui.components.TextLinkDefaults
import com.xjtu.toolbox.ui.glass.CouiToolbarActionButton
import com.xjtu.toolbox.ui.glass.MobileSearchInput
import top.yukonga.miuix.kmp.basic.Icon
import top.yukonga.miuix.kmp.theme.MiuixTheme

/** 首页搜索：顶栏是 COUI 搜索组件这一层，下面是搜索结果内容层，两者分开。 */
class MobileHomeSearch internal constructor(
    expandedState: androidx.compose.runtime.MutableState<Boolean>,
    queryState: androidx.compose.runtime.MutableState<String>,
    val keyboard: androidx.compose.ui.platform.SoftwareKeyboardController?,
) {
    var expanded by expandedState
    var query by queryState
}

@Composable
fun rememberMobileHomeSearch(): MobileHomeSearch {
    val expandedState = rememberSaveable { mutableStateOf(false) }
    val queryState = rememberSaveable { mutableStateOf("") }
    return MobileHomeSearch(
        expandedState,
        queryState,
        LocalSoftwareKeyboardController.current,
    )
}


/** Hosts without the platform COUI shader use the same input, focus and IME handling. */
@Composable
fun MobileSearchField(search: MobileHomeSearch) {
    if (!search.expanded) return
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        BoxWithConstraints(
            Modifier.weight(1f).height(40.dp).background(MiuixTheme.colorScheme.surfaceContainer, CircleShape),
        ) {
            MobileSearchInput(
                query = search.query, onQueryChange = { search.query = it }, onSearch = { search.keyboard?.hide() },
                placeholder = "搜索功能", fullWidth = constraints.maxWidth.toFloat(),
            )
        }
        TextLink(
            text = "取消",
            onClick = {
                search.query = ""
                search.expanded = false
                search.keyboard?.hide()
            },
            contentPadding = TextLinkDefaults.TouchPadding,
        )
    }
}

@Composable
fun MobileSearchButton(search: MobileHomeSearch) {
    CouiToolbarActionButton({ search.expanded = true }) {
        Icon(Icons.Default.Search, "搜索", modifier = Modifier.size(24.dp))
    }
}
