package com.xjtu.toolbox.home

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.xjtu.toolbox.nav.AppRoute
import com.xjtu.toolbox.platform.BackHandler
import com.xjtu.toolbox.ui.components.AppSearchBar
import com.xjtu.toolbox.ui.components.EmptyState
import com.xjtu.toolbox.ui.theme.serviceColor
import top.yukonga.miuix.kmp.basic.*
import top.yukonga.miuix.kmp.theme.MiuixTheme

/** For shells without a system search provider, search the same service catalogue as HomeScreen. */
@Composable
fun ServiceSearchContent(openable: Set<String>, onRoute: (AppRoute) -> Unit, onDismiss: () -> Unit) {
    BackHandler(onBack = onDismiss)
    var query by remember { mutableStateOf("") }
    val results = remember(query, openable) {
        AppServices.home.filter { service ->
            service.route.id in openable && (service.aliases + service.title + service.subtitle)
                .any { it.contains(query.trim(), ignoreCase = true) }
        }.distinctBy { it.route.id }
    }
    Column(Modifier.fillMaxSize().background(MiuixTheme.colorScheme.surface).imePadding().padding(16.dp)) {
        Row(verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
            AppSearchBar(query, { query = it }, "搜索校园服务", Modifier.weight(1f))
            TextButton("取消", onDismiss)
        }
        LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(vertical = 12.dp)) {
            items(results, key = { it.route.id }) { service ->
                BasicComponent(
                    title = service.title, summary = service.subtitle,
                    startAction = { Icon(HomeIcons.of(service.route), null, Modifier.padding(end = 12.dp),
                        tint = serviceColor(service.route.id)) },
                    onClick = { onRoute(service.route) },
                )
            }
            if (results.isEmpty()) item { EmptyState("没有匹配的服务") }
        }
    }
}
