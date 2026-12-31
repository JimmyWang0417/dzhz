package com.xjtu.toolbox.settings

import androidx.compose.runtime.Composable
import com.xjtu.toolbox.settings.l10n.SettingsStrings
import io.github.dzhz.ui.lists.SettingsCard
import io.github.dzhz.ui.lists.SmallTitle

/** 各端只传入当前可用的设置项，缺少的分组连同标题一起省略。 */
@Composable
fun DataPrivacySections(
    localData: @Composable () -> Unit,
    individual: (@Composable () -> Unit)? = null,
    cloudBackup: (@Composable () -> Unit)? = null,
    privacy: (@Composable () -> Unit)? = null,
) {
    val strings = SettingsStrings.current
    SmallTitle(strings.dataPrivacyLocal)
    SettingsCard(content = localData)
    if (individual != null) {
        SmallTitle(strings.dataPrivacyIndividual)
        SettingsCard(content = individual)
    }
    if (cloudBackup != null) {
        SmallTitle(strings.dataPrivacyCloud)
        SettingsCard(content = cloudBackup)
    }
    if (privacy != null) {
        SmallTitle(strings.dataPrivacyDiagnostics)
        SettingsCard(content = privacy)
    }
}
