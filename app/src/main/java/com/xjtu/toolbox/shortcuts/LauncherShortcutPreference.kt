package com.xjtu.toolbox.shortcuts

import com.xjtu.toolbox.home.AppService
import io.github.dzhz.ui.surface.LayerColors
import io.github.dzhz.ui.overlay.previewMenuAnchor
import io.github.dzhz.ui.overlay.rememberPreviewMenu
import io.github.dzhz.ui.overlay.PreviewMenu
import io.github.dzhz.ui.lists.ListRow
import io.github.dzhz.ui.controls.IconTile
import io.github.dzhz.ui.controls.AppCheckbox
import io.github.dzhz.ui.controls.PillButton
import io.github.dzhz.ui.feedback.NoticeTone
import io.github.dzhz.ui.feedback.NoticeBar
import io.github.dzhz.ui.theme.DzhzTheme
import androidx.compose.foundation.layout.*
import io.github.dzhz.ui.lists.ArrowPreference
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Apps
import androidx.compose.material.icons.filled.PushPin
import com.xjtu.toolbox.settings.SettingsColors
import com.xjtu.toolbox.settings.SettingsIcon
import androidx.compose.runtime.*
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
import io.github.dzhz.ui.overlay.RoundSheet
import com.xjtu.toolbox.app.l10n.AppStrings

@Composable
internal fun LauncherShortcutPreference() {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val demo = com.xjtu.toolbox.dev.DemoOptions.isActive()
    val agentEnabled = com.xjtu.toolbox.settings.SettingsStore().agentEnabled
    val candidates = remember(demo, agentEnabled) { LauncherShortcuts.candidates() }
    val limit = remember { LauncherShortcuts.limit(context) }
    var selected by remember(demo, agentEnabled) { mutableStateOf(LauncherShortcuts.selected(context)) }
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
    ArrowPreference(title = AppStrings.current.shortcutsTitle, summary = AppStrings.current.shortcutsSummary,
        startAction = { SettingsIcon(Icons.Default.Apps, SettingsColors.Blue) },
        onClick = { show = true })
    fun pick(id: String, on: Boolean) {
        val next = if (on) selected + id else selected - id
        selected = next
        LauncherShortcuts.save(context, next)
        saving = true
        scope.launch {
            try {
                if (!withContext(Dispatchers.IO) { LauncherShortcuts.sync(context) }) showBriefMessage(AppStrings.current.shortcutsSyncRetry)
            } finally { saving = false }
        }
    }
    fun pin(service: AppService) = when (LauncherShortcuts.pin(context, service)) {
        LauncherShortcuts.PinResult.Requested -> Unit
        LauncherShortcuts.PinResult.Unsupported -> showBriefMessage(AppStrings.current.shortcutsPinUnsupported)
        LauncherShortcuts.PinResult.NeedPermission -> {
            pinDenied = true
            showBriefMessage(AppStrings.current.shortcutsPinDeniedToast)
            LauncherShortcuts.openPermissionSettings(context)
        }
    }
    RoundSheet(
        show = show, title = AppStrings.current.shortcutsTitle, summary = AppStrings.current.shortcutsSheetSummary(limit),
        onDismissRequest = { show = false }, sideMargin = 8.dp,
    ) {
        Column {
            NoticeBar(AppStrings.current.shortcutsPinDeniedBanner, Modifier.padding(horizontal = 12.dp, vertical = 8.dp), visible = pinDenied, tone = NoticeTone.Warning,
                trailing = { PillButton(AppStrings.current.shortcutsGoEnable, { LauncherShortcuts.openPermissionSettings(context) }, small = true) })
            LazyColumn(Modifier.fillMaxWidth()) {
                items(candidates, key = { it.route.id }) { service ->
                    val on = service.route.id in selected
                    val canSelect = !saving && (on || selected.size < limit)
                    val menu = rememberPreviewMenu()
                    PreviewMenu(menu, containerColor = LayerColors.sheet) { option(AppStrings.current.shortcutsPinToHome, icon = Icons.Default.PushPin) { pin(service) } }
                    ListRow(
                        service.title, Modifier.previewMenuAnchor(menu), leading = { IconTile(HomeIcons.of(service.route), DzhzTheme.colors.accent, size = 36.dp) },
                        trailing = { AppCheckbox(on, null, enabled = canSelect) }, onClick = { if (canSelect) pick(service.route.id, !on) }, onLongClick = menu::open,
                    )
                }
            }
        }
    }
}
