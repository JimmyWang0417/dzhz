package com.xjtu.toolbox.mobile

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.xjtu.toolbox.platform.showFailure
import io.github.dzhz.ui.controls.Text
import io.github.dzhz.ui.lists.SettingsCard
import io.github.dzhz.ui.lists.SmallTitle
import io.github.dzhz.ui.lists.SwitchPreference
import io.github.dzhz.ui.theme.DzhzTheme
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

/** Platform-neutral specification for an external scene automation study nudge section. */
internal data class ExternalStudySceneSpec(
    val title: String,
    val toggleTitle: String,
    val toggleSummary: String,
    val syncFailed: String,
    val guideTitle: String,
    val guideSteps: List<String>,
    val privacyNote: String,
)

/**
 * Generic settings section for external system-automation study nudges.
 * All assistant-specific wording is supplied by the platform via [ExternalStudySceneSpec].
 */
@Composable
internal fun KtorExternalStudySceneSection(platform: KtorMobilePlatform) {
    val spec = platform.externalStudySceneSpec() ?: return
    val scope = rememberCoroutineScope()
    var enabled by remember(platform) { mutableStateOf(platform.externalStudySceneEnabled()) }
    var updating by remember { mutableStateOf(false) }

    Column(Modifier.fillMaxWidth()) {
        SmallTitle(spec.title)
        SettingsCard {
            SwitchPreference(
                title = spec.toggleTitle,
                checked = enabled,
                summary = spec.toggleSummary,
                onCheckedChange = { target ->
                    if (updating) return@SwitchPreference
                    updating = true
                    scope.launch {
                        try {
                            if (platform.setExternalStudySceneEnabled(target)) enabled = target
                            else showFailure(spec.syncFailed)
                        } catch (cancelled: CancellationException) {
                            throw cancelled
                        } catch (_: Exception) {
                            showFailure(spec.syncFailed)
                        } finally {
                            updating = false
                        }
                    }
                },
            )
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 12.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Text(spec.guideTitle, style = DzhzTheme.type.small, color = DzhzTheme.colors.ink)
                spec.guideSteps.forEach { step ->
                    Text(step, style = DzhzTheme.type.note, color = DzhzTheme.colors.muted)
                }
                Text(
                    spec.privacyNote,
                    modifier = Modifier.padding(top = 4.dp),
                    style = DzhzTheme.type.note,
                    color = DzhzTheme.colors.muted,
                )
            }
        }
    }
}
