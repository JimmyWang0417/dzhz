package com.xjtu.toolbox.settings

import io.github.dzhz.ui.surface.AppCardColor
import io.github.dzhz.ui.theme.Corners
import io.github.dzhz.ui.overlay.rememberElementAnchor
import io.github.dzhz.ui.overlay.morphSource
import androidx.compose.ui.Modifier
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.LocationOn
import androidx.compose.material.icons.filled.Person
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import com.xjtu.toolbox.profile.CallNames
import com.xjtu.toolbox.profile.UsualCampus
import com.xjtu.toolbox.settings.l10n.SettingsStrings
import com.xjtu.toolbox.ui.components.CallNameSheet
import com.xjtu.toolbox.ui.components.campusTitle
import com.xjtu.toolbox.ui.l10n.CommonStrings
import io.github.dzhz.ui.lists.ArrowPreference
import io.github.dzhz.ui.overlay.AppDropdownPreference
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** 「称呼」，点开的和首页问候语是同一处。 */
@Composable
internal fun CallNamePreference(account: String, fullName: String) {
    val strings = CommonStrings.current
    var editing by remember { mutableStateOf(false) }
    val anchor = rememberElementAnchor()
    ArrowPreference(
        title = strings.callNameSetting,
        modifier = Modifier.morphSource(anchor, containerColor = AppCardColor, topCornerRadius = Corners.Card),
        summary = CallNames.of(account, fullName).ifEmpty { strings.callNameHidden },
        startAction = { SettingsIcon(Icons.Default.Person, SettingsColors.Blue) },
        onClick = { editing = true },
    )
    CallNameSheet(editing, account, fullName, anchor) { editing = false }
}

@Composable
internal fun UsualCampusPreference(account: String) {
    val strings = SettingsStrings.current
    val chosen = UsualCampus.chosen(account)
    // 自动时写明现在算在哪个校区；要读课表，不在主线程算
    val auto by produceState<String?>(null, account, UsualCampus.revision) {
        value = if (chosen != null) null else withContext(Dispatchers.Default) { UsualCampus.of(account).campus }
    }
    AppDropdownPreference(
        title = strings.usualCampusTitle,
        items = listOf(auto?.let { strings.usualCampusAutoNow(campusTitle(it)) } ?: strings.usualCampusAuto) + UsualCampus.all.map(::campusTitle),
        selectedIndex = chosen?.let { UsualCampus.all.indexOf(it) + 1 } ?: 0,
        onSelectedIndexChange = { UsualCampus.choose(account, UsualCampus.all.getOrNull(it - 1)) },
        summary = strings.usualCampusSummary,
        startAction = { SettingsIcon(Icons.Default.LocationOn, SettingsColors.Green) },
    )
}
