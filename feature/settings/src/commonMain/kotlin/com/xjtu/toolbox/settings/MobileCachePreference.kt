package com.xjtu.toolbox.settings

import com.xjtu.toolbox.settings.l10n.SettingsStrings
import io.github.dzhz.ui.overlay.RoundDialog
import io.github.dzhz.ui.controls.PillButton
import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.xjtu.toolbox.platform.showBriefMessage
import io.github.dzhz.ui.lists.ArrowPreference
import com.xjtu.toolbox.util.formatByteSize
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

@Composable
fun MobileCachePreference(
    visit: suspend (clear: Boolean) -> Long,
    refresh: (() -> Unit)? = null,
) {
    var size by remember { mutableStateOf<String?>(null) }
    var confirming by remember { mutableStateOf(false) }
    var clearing by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    val access by rememberUpdatedState(visit)
    val notify by rememberUpdatedState(refresh)
    suspend fun measure() {
        size = try {
            formatByteSize(access(false))
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            "无法获取" // l10n-ignore — 匹配原始数据
        }
    }
    LaunchedEffect(Unit) { measure() }
    ArrowPreference(
        title = SettingsStrings.current.settingsClearCache,
        summary = if (clearing) SettingsStrings.current.mobileCachePreferenceClearing else size ?: SettingsStrings.current.settingsCacheCalculating,
        startAction = { SettingsIcon(Icons.Default.Refresh, SettingsColors.BlueGray) },
        onClick = { if (!clearing && size != null) confirming = true },
    )
    if (confirming) {
        val amount = size?.takeUnless { it == "无法获取" }?.let { SettingsStrings.current.mobileCachePreferenceAbout(it) }.orEmpty() // l10n-ignore — 匹配原始数据
        RoundDialog(
            show = true,
            title = SettingsStrings.current.settingsClearCache,
            summary = SettingsStrings.current.mobileCachePreferenceClearsCachedTimetablesGradesOther(amount),
            onDismissRequest = { confirming = false },
        ) {
            Row(Modifier.fillMaxWidth()) {
                PillButton(text = SettingsStrings.current.cancel, onClick = { confirming = false }, modifier = Modifier.weight(1f))
                Spacer(Modifier.width(20.dp))
                PillButton(
                    text = SettingsStrings.current.settingsClearCacheBtn,
                    onClick = {
                        confirming = false
                        if (!clearing) {
                            clearing = true
                            scope.launch {
                                try {
                                    val cleared = try {
                                        access(true)
                                        true
                                    } catch (cancelled: CancellationException) {
                                        throw cancelled
                                    } catch (_: Exception) {
                                        false
                                    }
                                    notify?.invoke()
                                    measure()
                                    showBriefMessage(if (cleared) SettingsStrings.current.settingsCacheCleared else SettingsStrings.current.settingsCacheClearFailed)
                                } finally {
                                    clearing = false
                                }
                            }
                        }
                    },
                    modifier = Modifier.weight(1f),
                    primary = true,
                )
            }
        }
    }
}
