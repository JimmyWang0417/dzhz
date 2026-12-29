package com.xjtu.toolbox.home

import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.LazyColumn
import io.github.dzhz.ui.feedback.EmptyState
import io.github.dzhz.ui.lists.SmallTitle
import io.github.dzhz.ui.overlay.RoundSheet
import io.github.dzhz.ui.controls.AppTile
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.xjtu.toolbox.home.l10n.HomeStrings

private const val PICKER_COLUMNS = 4

/** 往一个组里放功能：一格一个，按分类分段。已经放过的也列，允许再放一块。 */
@Composable
internal fun TilePickerSheet(show: Boolean, candidates: List<AppService>, onDismiss: () -> Unit, onPick: (AppService) -> Unit) {
    val strings = HomeStrings.current
    RoundSheet(show = show, title = strings.tilePickerTitle, onDismissRequest = onDismiss, sideMargin = 12.dp) {
        LazyColumn(Modifier.fillMaxWidth()) {
            if (candidates.isEmpty()) item { EmptyState(strings.tilePickerEmpty, compact = true) }
            // 内置功能按分类分段；插件页一个插件一段，小标题就是插件名
            pickerSections(candidates).forEach { (title, services) ->
                item(key = title) { SmallTitle(title) }
                items(services.chunked(PICKER_COLUMNS)) { row ->
                    Row(Modifier.fillMaxWidth()) {
                        row.forEach { service -> AppTile(HomeIcons.of(service.route, service.iconName), service.title, { onPick(service) }, Modifier.weight(1f), serviceTint(service)) }
                        repeat(PICKER_COLUMNS - row.size) { Spacer(Modifier.weight(1f)) }
                    }
                }
            }
        }
    }
}

/** 按出现顺序分段：内置功能按分类，插件页按插件名。 */
internal fun pickerSections(candidates: List<AppService>): List<Pair<String, List<AppService>>> {
    val sections = LinkedHashMap<String, MutableList<AppService>>()
    candidates.forEach { service ->
        val title = if (service.pluginPage) service.subtitle else service.category.title
        sections.getOrPut(title) { mutableListOf() } += service
    }
    return sections.map { it.key to it.value }
}

