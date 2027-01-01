package com.xjtu.toolbox.library

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.DeleteOutline
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.MoreHoriz
import androidx.compose.material.icons.filled.PushPin
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.RemoveCircleOutline
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.xjtu.toolbox.library.l10n.LibraryStrings
import com.xjtu.toolbox.library.l10n.LibraryStringsTable
import com.xjtu.toolbox.platform.showBriefMessage
import com.xjtu.toolbox.ui.l10n.CommonStrings
import io.github.dzhz.ui.controls.AppChipTabRow
import io.github.dzhz.ui.controls.AppIconButton
import io.github.dzhz.ui.controls.Icon
import io.github.dzhz.ui.controls.PillButton
import io.github.dzhz.ui.controls.Text
import io.github.dzhz.ui.controls.TextLink
import io.github.dzhz.ui.fields.TextField
import io.github.dzhz.ui.glass.GlassToolbarActionButton
import io.github.dzhz.ui.glass.LocalTabRoot
import io.github.dzhz.ui.glass.PageScaffold
import io.github.dzhz.ui.glass.ReportScrollPosition
import io.github.dzhz.ui.glass.tabContentPadding
import io.github.dzhz.ui.feedback.EmptyState
import io.github.dzhz.ui.feedback.overScrollVertical
import io.github.dzhz.ui.lists.ReorderRows
import io.github.dzhz.ui.overlay.AppDropdownMenu
import io.github.dzhz.ui.lists.ListRow
import io.github.dzhz.ui.overlay.DialogButtons
import io.github.dzhz.ui.overlay.RoundDialog
import io.github.dzhz.ui.overlay.RoundSheet
import io.github.dzhz.ui.page.LocalPageVisible
import io.github.dzhz.ui.page.ownsHorizontalDrag
import io.github.dzhz.ui.platform.BackHandler
import io.github.dzhz.ui.surface.SolidCard
import io.github.dzhz.ui.theme.DzhzTheme

@Composable
private fun LibraryShortcutRow(
    vm: LibraryViewModel,
    onEdit: () -> Unit,
    onPick: (FavoriteSeat) -> Unit,
) {
    val shortcuts = vm.savedFavorites.shortcuts
    val strings = LibraryStrings.current
    Column(Modifier.fillMaxWidth().padding(vertical = 6.dp)) {
        Row(
            Modifier.fillMaxWidth().padding(horizontal = 16.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(strings.shortcutSeats, style = DzhzTheme.type.body, fontWeight = FontWeight.SemiBold)
            TextLink(strings.editShortcutSeats, onEdit)
        }
        if (shortcuts.isEmpty()) {
            Text(strings.noShortcutSeats, Modifier.padding(horizontal = 16.dp, vertical = 4.dp),
                style = DzhzTheme.type.small, color = DzhzTheme.colors.muted)
        } else {
            BoxWithConstraints(Modifier.fillMaxWidth()) {
                val tileWidth = ((maxWidth - 40.dp) / 2).coerceIn(112.dp, 220.dp)
                LazyRow(
                    contentPadding = PaddingValues(horizontal = 16.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    items(shortcuts, key = { it.key }) { seat ->
                        SolidCard(
                            Modifier.width(tileWidth),
                            onClick = { onPick(seat) },
                            onClickLabel = strings.locateFavoriteSeat,
                            padding = PaddingValues(horizontal = 10.dp, vertical = 7.dp),
                        ) {
                            Row(horizontalArrangement = Arrangement.spacedBy(7.dp), verticalAlignment = Alignment.CenterVertically) {
                                Icon(Icons.Default.PushPin, null, Modifier.size(16.dp), tint = DzhzTheme.colors.accent)
                                Column {
                                    Text(strings.favoriteSeatNumber(seat.seatId), style = DzhzTheme.type.body,
                                        fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                    Text(vm.favoriteNote(seat, strings, includeCurrentCampus = false),
                                        style = DzhzTheme.type.note, color = DzhzTheme.colors.muted, maxLines = 1,
                                        overflow = TextOverflow.Ellipsis)
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

private data class FavoriteFilter(val name: String?) // null = 全部，空串 = 未分类
private data class CategoryEdit(val oldName: String?)
private data class LegacyLink(val seat: FavoriteSeat, val areaCode: String, val location: FavoriteLocation)

@Composable
internal fun LibraryFavoritesPage(
    vm: LibraryViewModel,
    onBack: () -> Unit,
    onPick: (FavoriteSeat) -> Unit,
    open: Boolean,
) {
    val strings = LibraryStrings.current
    val common = CommonStrings.current
    val visible = open && LocalPageVisible.current.value
    val saved = vm.savedFavorites
    val categories = saved.arrangement.categories
    var filter by rememberSaveable { mutableStateOf<String?>(null) }
    val active = filter?.takeIf { it.isEmpty() || it in categories }
    var editCategories by remember { mutableStateOf(false) }
    var editCategory by remember { mutableStateOf<CategoryEdit?>(null) }
    var deleteCategory by remember { mutableStateOf<String?>(null) }
    var removeSeat by remember { mutableStateOf<FavoriteSeat?>(null) }
    var linkSeat by remember { mutableStateOf<LegacyLink?>(null) }
    var shortlist by remember { mutableStateOf<List<String>?>(null) }
    var refresh by remember { mutableIntStateOf(0) }
    val shown = remember(saved, active) {
        saved.seats.filter { active == null || saved.category(it).orEmpty() == active }
    }
    var availability by remember(vm, vm.campus) { mutableStateOf(emptyMap<String, Boolean>()) }
    var checking by remember(vm, vm.campus) { mutableStateOf(emptySet<String>()) }
    LaunchedEffect(vm, refresh, vm.campus, visible, vm.campusSwitching) {
        if (!visible || vm.campusSwitching) return@LaunchedEffect
        val candidates = vm.favoriteAvailabilityCandidates(vm.savedFavorites.seats)
        checking = candidates.mapTo(mutableSetOf()) { it.key }
        try {
            vm.readFavoriteAvailability(candidates) { keys, states ->
                availability = availability - keys + states
                checking = checking - keys
            }
        } finally {
            checking = emptySet()
        }
    }

    val tabRoot = LocalTabRoot.current
    val insets = if (tabRoot) WindowInsets(0, 0, 0, 0) else {
        WindowInsets.systemBars.union(WindowInsets.displayCutout).only(WindowInsetsSides.Top + WindowInsetsSides.Horizontal)
    }
    val bottomInset = if (tabRoot) 0.dp else WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding()
    PageScaffold(
        title = strings.favoriteSeatsTitle,
        contentWindowInsets = insets,
        onBack = onBack,
        actions = {
            GlassToolbarActionButton(onClick = { refresh++ }) {
                Icon(Icons.Default.Refresh, contentDescription = common.refresh)
            }
            GlassToolbarActionButton(onClick = { editCategories = true }) {
                Icon(Icons.Default.Edit, contentDescription = strings.editFavoriteCategories)
            }
        },
        bottomContent = {
            // 两排都能横滑，在上面滑动不换底栏的页
            Column(Modifier.windowInsetsPadding(insets.only(WindowInsetsSides.Horizontal)).ownsHorizontalDrag()) {
                LibraryShortcutRow(vm, { shortlist = saved.shortcuts.map { it.key } }, onPick)
                AppChipTabRow(
                    options = (listOf(null) + categories + "").map(::FavoriteFilter),
                    selected = FavoriteFilter(active),
                    onSelect = { filter = it.name },
                    label = { when (val name = it.name) { null -> common.all; "" -> strings.uncategorizedSeats; else -> name } },
                )
            }
        },
    ) { page ->
        FavoriteSeatList(shown, saved.keys.isEmpty(), page.top, bottomInset, onShowAll = { filter = null }) { seat ->
            FavoriteSeatRow(
                vm = vm,
                seat = seat,
                available = availability[seat.key],
                checking = seat.key in checking,
                onPick = { onPick(seat) },
                onLink = { linkSeat = it },
                onRemove = { removeSeat = seat },
            )
        }
    }

    FavoriteCategoriesSheet(
        show = visible && editCategories,
        categories = categories,
        onDismiss = { editCategories = false },
        onEdit = { editCategory = CategoryEdit(it) },
        onDelete = { deleteCategory = it },
    )
    FavoriteCategoryDialog(editCategory.takeIf { visible }, categories, onDismiss = { editCategory = null }) { old, name ->
        vm.updateFavorites { it.arrangement.saveCategory(old, name) }
        if (old == null || filter == old) filter = name
        editCategory = null
    }
    RoundDialog(deleteCategory.takeIf { visible }, { deleteCategory = null },
        title = { strings.deleteFavoriteCategory }, summary = { strings.deleteFavoriteCategoryMessage(it) }, zIndex = 10f,
    ) { name ->
        DialogButtons(common.delete, {
            vm.updateFavorites { it.arrangement.deleteCategory(name) }
            if (filter == name) filter = ""
            deleteCategory = null
        }, cancel = common.cancel, onCancel = { deleteCategory = null }, danger = true)
    }
    RoundDialog(removeSeat.takeIf { visible }, { removeSeat = null },
        title = { strings.unfavoriteSeatDesc }, summary = { strings.removeFavoriteSeatMessage(it.seatId) },
    ) { seat ->
        DialogButtons(strings.unfavoriteSeatDesc, { vm.removeFavorite(seat); removeSeat = null },
            cancel = common.cancel, onCancel = { removeSeat = null }, danger = true)
    }
    RoundDialog(linkSeat.takeIf { visible }, { linkSeat = null },
        title = { strings.linkLegacySeat },
        summary = { strings.linkLegacySeatMessage(it.seat.seatId, it.location.label(strings)) },
    ) { link ->
        val sameArea = vm.selectedAreaCode == link.areaCode
        DialogButtons(common.confirm, {
            if (vm.selectedAreaCode == link.areaCode) vm.linkLegacy(link.seat)
            linkSeat = null
        }, cancel = common.cancel, onCancel = { linkSeat = null }, enabled = sameArea && vm.canLinkLegacy(link.seat))
    }
    ShortcutEditor(
        draft = shortlist.takeIf { visible },
        vm = vm,
        onDraft = { update -> shortlist = shortlist?.let(update) },
        onDismiss = { shortlist = null },
        onDone = { draft ->
            vm.updateFavorites { current ->
                current.arrangement.copy(shortcuts = draft.filter { it in current.keys && FavoriteSeat(it).areaCode != null })
            }
            shortlist = null
        },
    )
}

@Composable
private fun FavoriteSeatList(
    seats: List<FavoriteSeat>,
    noFavorites: Boolean,
    topPadding: Dp,
    bottomInset: Dp,
    onShowAll: () -> Unit,
    row: @Composable (FavoriteSeat) -> Unit,
) {
    val strings = LibraryStrings.current
    val state = rememberLazyListState()
    ReportScrollPosition(state)
    LazyColumn(
        state = state,
        modifier = Modifier.fillMaxSize().overScrollVertical(),
        contentPadding = tabContentPadding(PaddingValues(start = 16.dp, end = 16.dp, top = topPadding + 6.dp, bottom = 16.dp + bottomInset)),
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        if (seats.isEmpty()) item {
            if (noFavorites) {
                EmptyState(strings.noFavoriteSeats, subtitle = strings.favoriteSeatsEmptyHint, modifier = Modifier.fillParentMaxSize())
            } else {
                EmptyState(strings.noSeatsInCategory, modifier = Modifier.fillParentMaxSize()) {
                    TextLink(strings.showAllFavoriteSeats, onClick = onShowAll)
                }
            }
        }
        items(seats, key = { it.key }) { seat -> row(seat) }
    }
}

@Composable
private fun FavoriteSeatRow(
    vm: LibraryViewModel,
    seat: FavoriteSeat,
    available: Boolean?,
    checking: Boolean,
    onPick: () -> Unit,
    onLink: (LegacyLink) -> Unit,
    onRemove: () -> Unit,
) {
    val strings = LibraryStrings.current
    val saved = vm.savedFavorites
    val legacy = seat.areaCode == null
    val link = {
        if (vm.canLinkLegacy(seat)) onLink(LegacyLink(seat, vm.selectedAreaCode, vm.currentFavoriteLocation()))
        else showBriefMessage(strings.linkLegacySeatHint)
    }
    SolidCard(Modifier.fillMaxWidth()) {
        ListRow(
            title = strings.favoriteSeatNumber(seat.seatId),
            note = vm.favoriteNote(seat, strings),
            onClick = if (legacy) link else onPick,
            onClickLabel = if (legacy) strings.linkLegacySeat else strings.locateFavoriteSeat,
            trailing = {
                Text(
                    when (available) {
                        true -> strings.listSeatFree
                        false -> strings.listSeatUnavailable
                        null -> if (checking) strings.favoriteStatusLoading else strings.favoriteStatusUnknown
                    },
                    style = DzhzTheme.type.note,
                    color = if (available == true) DzhzTheme.colors.accent else DzhzTheme.colors.muted,
                )
                FavoriteSeatMenu(
                    categories = saved.arrangement.categories,
                    selected = saved.category(seat),
                    onCategory = { category ->
                        vm.updateFavorites { current ->
                            val arrangement = current.arrangement
                            if (seat.key !in current.keys) arrangement
                            else arrangement.copy(categoryBySeat = when {
                                category == null -> arrangement.categoryBySeat - seat.key
                                category in arrangement.categories -> arrangement.categoryBySeat + (seat.key to category)
                                else -> arrangement.categoryBySeat
                            })
                        }
                    },
                    onLink = link.takeIf { legacy },
                    onRemove = onRemove,
                )
            },
        )
    }
}

@Composable
private fun FavoriteSeatMenu(
    categories: List<String>,
    selected: String?,
    onCategory: (String?) -> Unit,
    onLink: (() -> Unit)?,
    onRemove: () -> Unit,
) {
    val strings = LibraryStrings.current
    var expanded by remember { mutableStateOf(false) }
    Box {
        AppIconButton(onClick = { expanded = true }) {
            Icon(Icons.Default.MoreHoriz, strings.favoriteSeatActions)
        }
        AppDropdownMenu(expanded, onDismissRequest = { expanded = false }) {
            if (onLink != null) option(strings.linkLegacySeat, onClick = onLink)
            if (categories.isNotEmpty()) submenu(strings.moveFavoriteSeat, summary = selected ?: strings.uncategorizedSeats) {
                option(strings.uncategorizedSeats, selected = selected == null) { onCategory(null) }
                categories.forEach { name -> option(name, selected = name == selected) { onCategory(name) } }
            }
            option(strings.unfavoriteSeatDesc, onClick = onRemove)
        }
    }
}

@Composable
private fun FavoriteCategoriesSheet(
    show: Boolean,
    categories: List<String>,
    onDismiss: () -> Unit,
    onEdit: (String?) -> Unit,
    onDelete: (String) -> Unit,
) {
    val strings = LibraryStrings.current
    val common = CommonStrings.current
    RoundSheet(show, onDismiss, title = strings.editFavoriteCategories, halfFirst = false) {
        LazyColumn(contentPadding = PaddingValues(horizontal = 12.dp, vertical = 4.dp)) {
            item {
                ListRow(strings.newFavoriteCategory, leading = { Icon(Icons.Default.Add, null) }, onClick = { onEdit(null) })
            }
            items(categories, key = { it }) { name ->
                ListRow(name, trailing = {
                    AppIconButton(onClick = { onEdit(name) }) { Icon(Icons.Default.Edit, strings.renameFavoriteCategory) }
                    AppIconButton(onClick = { onDelete(name) }, danger = true) { Icon(Icons.Default.DeleteOutline, common.delete) }
                })
            }
        }
    }
}

@Composable
private fun FavoriteCategoryDialog(
    edit: CategoryEdit?,
    categories: List<String>,
    onDismiss: () -> Unit,
    onSave: (String?, String) -> Unit,
) {
    val strings = LibraryStrings.current
    val common = CommonStrings.current
    RoundDialog(edit, onDismiss,
        title = { if (it.oldName == null) strings.newFavoriteCategory else strings.renameFavoriteCategory },
        zIndex = 10f,
    ) { item ->
        var input by remember(item) { mutableStateOf(item.oldName.orEmpty()) }
        val name = input.trim()
        val duplicate = name != item.oldName && (name in categories || name == common.all || name == strings.uncategorizedSeats)
        Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
            TextField(
                value = input, onValueChange = { input = it }, modifier = Modifier.fillMaxWidth(),
                label = strings.favoriteCategoryName, singleLine = true,
                error = strings.favoriteCategoryExists.takeIf { duplicate },
            )
            DialogButtons(common.save, { onSave(item.oldName, name) }, cancel = common.cancel, onCancel = onDismiss,
                enabled = name.isNotEmpty() && !duplicate)
        }
    }
}

@Composable
private fun ShortcutEditor(
    draft: List<String>?,
    vm: LibraryViewModel,
    onDraft: ((List<String>) -> List<String>) -> Unit,
    onDismiss: () -> Unit,
    onDone: (List<String>) -> Unit,
) {
    val strings = LibraryStrings.current
    val visible = LocalPageVisible.current.value
    var adding by remember { mutableStateOf(false) }
    val close = { if (adding) adding = false else onDismiss() }
    BackHandler(enabled = visible && draft != null && adding) { adding = false }
    RoundSheet(
        item = draft,
        onDismissRequest = close,
        title = { if (adding) strings.addFavoriteShortcut else strings.editShortcutSeats },
        halfFirst = false,
        onClosed = { adding = false },
    ) { order ->
        Column(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 6.dp)) {
            if (adding) {
                val available = vm.savedFavorites.seats.filter { it.areaCode != null && it.key !in order }
                LazyColumn(Modifier.weight(1f, fill = false)) {
                    items(available, key = { it.key }) { seat ->
                        ListRow(
                            strings.favoriteSeatNumber(seat.seatId), note = vm.favoriteNote(seat, strings),
                            leading = { Icon(Icons.Default.Add, null) }, onClick = { onDraft { it + seat.key }; adding = false },
                        )
                    }
                    if (available.isEmpty()) item {
                        EmptyState(strings.noSeatsForShortcut, compact = true)
                    }
                }
                TextLink(CommonStrings.current.cancel, { adding = false }, Modifier.align(Alignment.CenterHorizontally))
            } else {
                Column(Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState())) {
                    ReorderRows(
                        items = order.map(::FavoriteSeat),
                        key = { it.key },
                        onMove = { from, to -> onDraft { it.toMutableList().apply { add(to, removeAt(from)) } } },
                        rowHeight = 68.dp,
                    ) { seat ->
                        ListRow(
                            strings.favoriteSeatNumber(seat.seatId), modifier = Modifier.weight(1f),
                            note = vm.favoriteNote(seat, strings), titleLines = 1, noteLines = 1,
                            contentPadding = PaddingValues(horizontal = 8.dp),
                            trailing = { AppIconButton({ onDraft { it - seat.key } }) {
                                Icon(Icons.Default.RemoveCircleOutline, strings.removeFavoriteShortcut)
                            } },
                        )
                    }
                    ListRow(strings.addFavoriteShortcut, leading = { Icon(Icons.Default.Add, null) }, onClick = { adding = true })
                }
                PillButton(strings.finishShortcutEditing, { onDone(order) }, Modifier.fillMaxWidth(), primary = true)
            }
        }
    }
}

@Composable
internal fun FavoriteCampusDialog(
    seat: FavoriteSeat?,
    vm: LibraryViewModel,
    onDismiss: () -> Unit,
    onConfirm: (FavoriteSeat) -> Unit,
) {
    val strings = LibraryStrings.current
    val common = CommonStrings.current
    RoundDialog(seat, onDismiss,
        title = { strings.switchCampusForFavorite },
        summary = { strings.switchCampusForFavoriteMessage(vm.favoriteNote(it, strings)) },
    ) { shown ->
        DialogButtons(common.confirm, { onConfirm(shown) }, cancel = common.cancel, onCancel = onDismiss)
    }
}

private fun LibraryViewModel.favoriteNote(
    seat: FavoriteSeat,
    strings: LibraryStringsTable,
    includeCurrentCampus: Boolean = true,
): String {
    val location = favoriteLocation(seat) ?: return strings.legacyFavoriteLocation
    val campus = LibraryCampus.byId(location.campusId)
    return location.label(strings, includeCampus = includeCurrentCampus || campus != this.campus)
}

private fun FavoriteLocation.label(strings: LibraryStringsTable, includeCampus: Boolean = true): String {
    val campus = LibraryCampus.byId(campusId)
    val floor = floorCode.takeIf { it.isNotEmpty() }?.let { campus?.localizedFloorLabel(it, strings) }
    return listOfNotNull(campus?.localizedName(strings)?.takeIf { includeCampus }, floor?.takeIf { it != areaName }, areaName)
        .joinToString(" · ")
}
