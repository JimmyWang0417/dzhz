package com.xjtu.toolbox.shortcuts

import com.xjtu.toolbox.app.l10n.AppStrings
import androidx.compose.foundation.layout.*
import io.github.dzhz.ui.lists.ArrowPreference
import io.github.dzhz.ui.lists.SwitchPreference
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.PushPin
import com.xjtu.toolbox.settings.LauncherPreference
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.xjtu.toolbox.home.HomeIcons
import com.xjtu.toolbox.platform.showBriefMessage
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import top.yukonga.miuix.kmp.basic.Icon
import top.yukonga.miuix.kmp.basic.IconButton
import top.yukonga.miuix.kmp.basic.Text
import com.xjtu.toolbox.ui.overlay.OverlayBottomSheet
import top.yukonga.miuix.kmp.theme.MiuixTheme

@Composable
internal fun LauncherShortcutPreference() {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val demo = com.xjtu.toolbox.dev.DemoOptions.isActive()
    val candidates = remember(demo) { LauncherShortcuts.candidates() }
    val limit = remember { LauncherShortcuts.limit(context) }
    var selected by remember(demo) { mutableStateOf(LauncherShortcuts.selected(context)) }
    var show by remember { mutableStateOf(false) }
    var saving by remember { mutableStateOf(false) }
    // 去系统权限页改完回来要重新查一次
    var pinDenied by remember { mutableStateOf(LauncherShortcuts.pinPermissionDenied(context)) }
    val lifecycleOwner = LocalLifecycleOwner.current
    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) pinDenied = LauncherShortcuts.pinPermissionDenied(context)
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }
    LauncherPreference { show = true }
    if (show) OverlayBottomSheet(show = true, title = AppStrings.current.shortcutsTitle, onDismissRequest = { show = false }) {
        Column {
            Text(AppStrings.current.launcherShortcutPreferenceLongPressIconUpShortcuts(limit),
                style = MiuixTheme.textStyles.footnote1, modifier = Modifier.padding(horizontal = 20.dp, vertical = 8.dp))
            if (pinDenied) {
                ArrowPreference(
                    title = AppStrings.current.launcherShortcutPreferenceHomeScreenShortcutPermissionOff,
                    summary = AppStrings.current.launcherShortcutPreferenceEnableHomeScreenShortcuts,
                    onClick = { LauncherShortcuts.openPermissionSettings(context) },
                )
            }
            LazyColumn(Modifier.fillMaxWidth().heightIn(max = 480.dp).navigationBarsPadding()) {
                items(candidates, key = { it.route.id }) { service ->
                    val canSelect = !saving && (service.route.id in selected || selected.size < limit)
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        SwitchPreference(title = service.title, checked = service.route.id in selected,
                            enabled = canSelect,
                            modifier = Modifier.weight(1f),
                            startAction = { Icon(HomeIcons.of(service.route), null, modifier = Modifier.size(22.dp),
                                tint = MiuixTheme.colorScheme.onSurface.copy(alpha = if (canSelect) 1f else .3f)) },
                            onCheckedChange = { checked ->
                                val next = if (checked) selected + service.route.id else selected - service.route.id
                                selected = next
                                LauncherShortcuts.save(context, next)
                                saving = true
                                scope.launch {
                                    try {
                                        if (!withContext(Dispatchers.IO) { LauncherShortcuts.sync(context) })
                                            showBriefMessage(AppStrings.current.shortcutsSyncRetry)
                                    } finally { saving = false }
                                }
                            })
                        IconButton(onClick = {
                            when (LauncherShortcuts.pin(context, service)) {
                                LauncherShortcuts.PinResult.Requested -> Unit
                                LauncherShortcuts.PinResult.Unsupported -> showBriefMessage(AppStrings.current.shortcutsPinUnsupported)
                                LauncherShortcuts.PinResult.NeedPermission -> {
                                    pinDenied = true
                                    showBriefMessage(AppStrings.current.shortcutsPinDeniedToast)
                                    LauncherShortcuts.openPermissionSettings(context)
                                }
                            }
                        }, modifier = Modifier.padding(end = 12.dp)) {
                            Icon(Icons.Default.PushPin, AppStrings.current.launcherShortcutPreferenceAddHomeScreen(service.title), tint = MiuixTheme.colorScheme.primary, modifier = Modifier.size(20.dp))
                        }
                    }
                }
            }
        }
    }
}
