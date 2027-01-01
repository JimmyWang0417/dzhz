package com.xjtu.toolbox.campusmap

import com.xjtu.toolbox.ui.components.campusTitle
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.displayCutout
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.systemBars
import androidx.compose.foundation.layout.union
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Layers
import androidx.compose.material.icons.filled.MyLocation
import androidx.compose.material.icons.filled.Remove
import androidx.compose.material.icons.filled.SwapVert
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.xjtu.toolbox.campus.l10n.CampusStrings
import com.xjtu.toolbox.campus.l10n.CampusStringsTable
import com.xjtu.toolbox.platform.KeyValueStore
import com.xjtu.toolbox.platform.keyValueStore
import com.xjtu.toolbox.platform.showBriefMessage
import com.xjtu.toolbox.ui.components.CampusMapExplorer
import com.xjtu.toolbox.ui.components.CampusMapState
import com.xjtu.toolbox.ui.components.SearchFromTop
import com.xjtu.toolbox.ui.components.rememberCampusMapState
import com.xjtu.toolbox.ui.l10n.CommonStrings
import com.xjtu.toolbox.util.searchRanked
import io.github.dzhz.ui.controls.AppChipTabRow
import io.github.dzhz.ui.controls.AppIconButton
import io.github.dzhz.ui.controls.Icon
import io.github.dzhz.ui.controls.PillButton
import io.github.dzhz.ui.controls.Text
import io.github.dzhz.ui.controls.TextLink
import io.github.dzhz.ui.feedback.EmptyState
import io.github.dzhz.ui.fields.SearchField
import io.github.dzhz.ui.glass.PageScaffold
import io.github.dzhz.ui.glass.ReportScrollPosition
import io.github.dzhz.ui.input.LocalInputProfile
import io.github.dzhz.ui.lists.ListRow
import io.github.dzhz.ui.overlay.DialogButtons
import io.github.dzhz.ui.overlay.RoundDialog
import io.github.dzhz.ui.platform.BackHandler
import io.github.dzhz.ui.surface.SolidCard
import io.github.dzhz.ui.theme.DzhzTheme
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch

/**
 * 校园地图：内置离线校区数据（免登录），并支持切换匿名联网 WGS-84 瓦片底图填充周边区域。
 * 能搜地点/楼翼/教室号、按类别筛选，沿校内道路算步行路线。
 *
 * [initialPlace] 是从别处带过来要看的地点（楼名或教室号）；[locate] 取一次当前位置，这一端不能定位时为 null。
 */
@Composable
fun CampusMapScreen(
    initialPlace: String,
    onBack: () -> Unit,
    locate: (suspend () -> Pair<Double, Double>?)? = null,
) {
    val initial = remember(initialPlace) { initialPlace.takeIf { it.isNotBlank() }?.let { CampusMaps.find(it) } }
    var campus by rememberSaveable { mutableStateOf((initial?.first ?: CampusMaps.all.first()).campus) }
    val map = CampusMaps.all.first { it.campus == campus }
    val state = rememberCampusMapState(map)
    val tileLoader = rememberCampusTileLoader()
    val prefs = remember { keyValueStore("campus_map") }
    var underlayState by remember { mutableStateOf(CampusMapUnderlayPrefs.read(prefs)) }
    val showUnderlay = underlayState.showUnderlay
    val showUnderlayPrompt = underlayState.shouldPrompt
    val underlaySaveFailed = underlayState.saveFailed
    val scope = rememberCoroutineScope()
    val strings = CampusStrings.current

    var query by rememberSaveable { mutableStateOf("") }
    // 各校区有的类别不一样，换校区就回到全部
    var kind by remember(map) { mutableStateOf<PlaceKind?>(null) }
    var selected by remember { mutableStateOf(initial?.second) }
    var trip by remember { mutableStateOf<Trip?>(null) }
    var here by remember { mutableStateOf<Pair<Double, Double>?>(null) }
    var locating by remember { mutableStateOf(false) }
    /** 刚定位到、要移过去看的位置。 */
    var focus by remember { mutableStateOf<Pair<Double, Double>?>(null) }
    var cover by remember { mutableFloatStateOf(0f) }
    val bottomCover = cover
    SideEffect { state.bottomCover = bottomCover }

    /** 当前位置在这个校区附近时，可以当起点用。 */
    val herePlace = here?.let { (lat, lon) -> CampusMaps.originAt(lat, lon)?.takeIf { it.map === map }?.place }
    val route = remember(map, trip) { trip?.let { t -> t.start?.let { CampusRoads.route(map, it, t.end) } } }

    LaunchedEffect(initialPlace) {
        if (initialPlace.isNotBlank() && initial == null) showBriefMessage(strings.mapPlaceNotFound(CampusMaps.buildingOf(initialPlace)))
    }
    // 选了地点、定好路线就把它们移到看得见的地方；刚进页面时等地图量好大小
    LaunchedEffect(state, selected, trip, route) {
        snapshotFlow { state.view }.first { it.width > 0 }
        val points = route?.points ?: listOfNotNull(trip?.start, trip?.end ?: selected).map { it.lat to it.lon }
        state.show(points)
    }
    LaunchedEffect(state, focus) {
        val at = focus ?: return@LaunchedEffect
        snapshotFlow { state.view }.first { it.width > 0 }
        state.show(listOf(at))
        focus = null
    }

    fun leave() { selected = null; trip = null }
    fun open(place: CampusPlace, on: CampusMapData = map) {
        query = ""
        if (on.campus != campus) { campus = on.campus; trip = null }
        val going = trip
        // 正在选起点时，点到的就是起点
        if (going != null && going.start == null && place !== going.end) trip = going.copy(start = place)
        else { trip = null; selected = place }
    }
    fun chooseUnderlay(enabled: Boolean) {
        underlayState = CampusMapUnderlayPrefs.saveChoice(prefs, enabled)
    }
    fun toggleUnderlay() {
        chooseUnderlay(!showUnderlay)
    }
    fun findMe() {
        val ask = locate ?: return
        if (locating) return
        locating = true
        val asked = Triple(campus, selected, trip)
        scope.launch {
            try {
                val found = ask()
                val at = found?.let { (lat, lon) -> CampusMaps.originAt(lat, lon) }
                when {
                    found == null -> showBriefMessage(strings.mapLocateFailed)
                    at == null -> showBriefMessage(strings.mapNotNearCampus)
                    // 等定位的时候又点了别的，就只标出位置
                    asked != Triple(campus, selected, trip) -> { here = found }
                    else -> {
                        if (at.map.campus != campus) { campus = at.map.campus; leave() }
                        here = found
                        val going = trip
                        if (going != null && going.start == null) trip = going.copy(start = at.place) else focus = found
                    }
                }
            } finally {
                locating = false
            }
        }
    }

    fun startFromHere() {
        val going = trip
        if (herePlace != null && going != null) trip = going.copy(start = herePlace) else findMe()
    }

    // 看着地点或路线时，返回先收起它们；首次提示弹窗优先响应返回键
    BackHandler(enabled = !showUnderlayPrompt && (trip != null || selected != null), onBack = ::leave)
    BackHandler(enabled = showUnderlayPrompt) { chooseUnderlay(false) }

    PageScaffold(
        title = strings.mapTitle,
        onBack = onBack,
        actions = {
            AppIconButton(::toggleUnderlay) {
                Icon(
                    Icons.Default.Layers,
                    strings.mapToggleUnderlay,
                    Modifier.size(20.dp),
                    tint = if (showUnderlay) DzhzTheme.colors.accent else DzhzTheme.colors.muted,
                )
            }
        },
        bottomContent = {
            Column(Modifier.windowInsetsPadding(WindowInsets.systemBars.union(WindowInsets.displayCutout).only(WindowInsetsSides.Horizontal)).widthIn(max = PANEL_WIDTH)) {
                SearchField(query, { query = it }, Modifier.padding(start = 16.dp, top = 4.dp, end = 16.dp), label = strings.mapSearchHint)
                OpensDown(
                    open = query.isNotBlank(),
                    row = { AppChipTabRow(CampusMaps.all.map { it.campus }, campus, { campus = it; leave() }, { campusShortLabel(it, strings) }) },
                ) { SearchResults(query, map) { on, place -> open(place, on) } }
            }
        },
    ) { page ->
        // 地图铺到顶栏后面，顶栏一直有底，楼名不和标题混在一起
        ReportScrollPosition({ true })
        val topCover = with(LocalDensity.current) { page.top.toPx() }
        SideEffect { state.topCover = topCover }
        Box(Modifier.fillMaxSize()) {
            CampusMapExplorer(
                map = map,
                state = state,
                onPick = { open(it) },
                selected = if (trip == null) selected else null,
                kind = kind,
                route = route?.points ?: trip?.let { t -> t.start?.let { listOf(it.lat to it.lon, t.end.lat to t.end.lon) } }.orEmpty(),
                start = trip?.start,
                end = trip?.end,
                here = here,
                tileLoader = tileLoader,
                showUnderlay = showUnderlay,
            )

            Column(
                Modifier.align(Alignment.BottomStart).widthIn(max = PANEL_WIDTH).fillMaxWidth().padding(12.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Row(
                    Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.Bottom,
                ) {
                    Text(
                        if (showUnderlay) strings.mapAttributionOnline else strings.mapAttributionOffline,
                        style = DzhzTheme.type.note.copy(fontSize = 9.sp),
                        color = DzhzTheme.colors.muted,
                        modifier = Modifier.padding(start = 4.dp, bottom = 2.dp),
                    )
                    MapButtons(
                        state = state,
                        canLocate = locate != null,
                        onLocate = ::findMe,
                    )
                }
                if (underlaySaveFailed) {
                    SolidCard(
                        Modifier.fillMaxWidth(),
                        padding = PaddingValues(horizontal = 14.dp, vertical = 10.dp),
                    ) {
                        Row(
                            Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(12.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(
                                strings.mapUnderlaySaveFailed,
                                style = DzhzTheme.type.note,
                                color = DzhzTheme.colors.muted,
                                modifier = Modifier.weight(1f),
                            )
                            TextLink(strings.mapUnderlaySaveRetry, onClick = { chooseUnderlay(showUnderlay) })
                        }
                    }
                }
                SolidCard(
                    Modifier.fillMaxWidth().onSizeChanged {
                        val next = it.height.toFloat()
                        cover = next
                        state.bottomCover = next
                    },
                    padding = PaddingValues(vertical = 14.dp),
                ) {
                    val going = trip
                    val place = selected
                    when {
                        going != null -> TripPanel(
                            going, route,
                            onSwap = { going.start?.let { trip = Trip(start = going.end, end = it) } },
                            onChangeStart = { trip = going.copy(start = null) },
                            onUseHere = if (locate != null) ::startFromHere else null,
                            onClose = ::leave,
                        )
                        place != null -> PlacePanel(
                            map, place, herePlace,
                            onGo = { trip = Trip(start = herePlace, end = place) },
                            onClose = ::leave,
                        )
                        else -> BrowsePanel(map, kind, herePlace, onKind = { kind = it }, onPick = { open(it) })
                    }
                }
            }
        }
    }

    if (showUnderlayPrompt) {
        RoundDialog(
            show = true,
            title = strings.mapUnderlayPromptTitle,
            onDismissRequest = { chooseUnderlay(false) },
        ) {
            Text(
                strings.mapUnderlayPromptBody,
                style = DzhzTheme.type.small,
                color = DzhzTheme.colors.muted,
            )
            DialogButtons(
                strings.mapUnderlayPromptEnable,
                { chooseUnderlay(true) },
                cancel = strings.mapUnderlayPromptOffline,
                onCancel = { chooseUnderlay(false) },
            )
        }
    }
}

/** 从 [start] 去 [end]；还没选起点时 [start] 为 null。 */
private data class Trip(val start: CampusPlace?, val end: CampusPlace)

internal data class UnderlayPrefState(
    val showUnderlay: Boolean,
    val shouldPrompt: Boolean,
    val saveFailed: Boolean = false,
)

internal object CampusMapUnderlayPrefs {
    const val UNDERLAY_PREF_KEY = "show_online_underlay"
    const val UNDERLAY_PROMPTED_KEY = "online_underlay_prompted"

    fun read(prefs: KeyValueStore): UnderlayPrefState {
        val hasChoice = prefs.contains(UNDERLAY_PREF_KEY)
        val prompted = prefs.getBoolean(UNDERLAY_PROMPTED_KEY, false)
        return UnderlayPrefState(
            showUnderlay = if (hasChoice) prefs.getBoolean(UNDERLAY_PREF_KEY, false) else false,
            shouldPrompt = !prompted && !hasChoice,
        )
    }

    fun saveChoice(prefs: KeyValueStore, enabled: Boolean): UnderlayPrefState {
        val persisted = runCatching {
            prefs.putBoolean(UNDERLAY_PREF_KEY, enabled)
            prefs.putBoolean(UNDERLAY_PROMPTED_KEY, true)
        }.isSuccess
        return UnderlayPrefState(showUnderlay = enabled, shouldPrompt = false, saveFailed = !persisted)
    }
}

private val PANEL_WIDTH = 460.dp
private val PlacePanelPadding = Modifier.padding(horizontal = 16.dp)

/** 先认课表里的楼名、楼翼和教室号，再按名字、别名和拼音找；全部校区都找，正在看的排前面。 */
internal fun searchCampusPlaces(query: String, current: CampusMapData): List<Pair<CampusMapData, CampusPlace>> {
    val maps = listOf(current) + CampusMaps.all.filter { it !== current }
    val direct = CampusMaps.find(query, current.campus) ?: CampusMaps.find(query)
    return (listOfNotNull(direct) + maps.flatMap { map -> map.places.searchRanked(query) { listOf(it.name) + it.aliases }.map { map to it } })
        .distinctBy { it.second }
        .take(20)
}

/** 结果下面那行：类别、校区，有补充说明的接在后面。 */
internal fun campusPlaceNote(map: CampusMapData, place: CampusPlace, strings: CampusStringsTable): String =
    strings.mapSearchItemNote(place.kind.localizedLabel(strings), campusTitle(map.campus)) +
        place.note.takeIf { it.isNotEmpty() }?.let { " · $it" }.orEmpty()

/** 平时是 [row]；[open] 时换成 [list]，从同一处往下展开，盖在地图上。高度一直按 [row] 算，顶栏和地图不跟着动。 */
@Composable
private fun OpensDown(open: Boolean, row: @Composable () -> Unit, list: @Composable () -> Unit) =
    Layout({ row(); if (open) list() }) { measurables, constraints ->
        val parts = measurables.map { it.measure(constraints.copy(minHeight = 0)) }
        layout(parts.first().width, parts.first().height) { parts.last().place(0, 0) }
    }

@Composable
private fun SearchResults(query: String, current: CampusMapData, onPick: (CampusMapData, CampusPlace) -> Unit) {
    val strings = CampusStrings.current
    val found = remember(query, current) { searchCampusPlaces(query, current) }
    val listState = rememberLazyListState()
    SearchFromTop(listState, query, found)
    SolidCard(Modifier.navigationBarsPadding().imePadding().fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp)) {
        if (found.isEmpty()) {
            EmptyState(strings.mapSearchEmpty(query), modifier = Modifier.fillMaxWidth().padding(vertical = 16.dp))
        } else LazyColumn(Modifier.heightIn(max = 300.dp), listState) {
            items(found) { (map, place) ->
                ListRow(
                    place.name,
                    note = campusPlaceNote(map, place, strings),
                    onClick = { onPick(map, place) },
                )
            }
        }
    }
}

@Composable
private fun MapButtons(
    state: CampusMapState,
    canLocate: Boolean,
    onLocate: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val scope = rememberCoroutineScope()
    val strings = CampusStrings.current
    val pointer = LocalInputProfile.current.isPointer
    if (!pointer && !canLocate) return
    SolidCard(modifier) {
        // 触屏用双指缩放；鼠标没有双指，给两个按钮
        if (pointer) {
            AppIconButton({ scope.launch { state.zoomBy(1.6f) } }) { Icon(Icons.Default.Add, strings.mapZoomIn, Modifier.size(20.dp), tint = DzhzTheme.colors.ink) }
            AppIconButton({ scope.launch { state.zoomBy(1 / 1.6f) } }) { Icon(Icons.Default.Remove, strings.mapZoomOut, Modifier.size(20.dp), tint = DzhzTheme.colors.ink) }
        }
        if (canLocate) AppIconButton(onLocate) { Icon(Icons.Default.MyLocation, strings.mapMyLocation, Modifier.size(20.dp), tint = DzhzTheme.colors.ink) }
    }
}

@Composable
private fun PanelTitle(title: String, note: String, onClose: () -> Unit) {
    Row(PlacePanelPadding.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text(title, style = DzhzTheme.type.body, fontWeight = FontWeight.SemiBold)
            if (note.isNotEmpty()) Text(note, style = DzhzTheme.type.note, color = DzhzTheme.colors.muted)
        }
        TextLink(CommonStrings.current.close, onClose)
    }
}

@Composable
private fun PlacePanel(map: CampusMapData, place: CampusPlace, here: CampusPlace?, onGo: () -> Unit, onClose: () -> Unit) {
    val strings = CampusStrings.current
    val away = here?.let { remember(map, it, place, strings) { walkText(map, it, place, strings) } }
    val subtitle = listOfNotNull(
        place.kind.localizedLabel(strings),
        campusTitle(map.campus),
        away?.let { strings.mapDistanceAway(it) },
        place.note.takeIf { it.isNotEmpty() },
    ).joinToString("，")
    PanelTitle(place.name, subtitle, onClose)
    PillButton(strings.mapGoHere, onGo, PlacePanelPadding.padding(top = 12.dp).fillMaxWidth(), primary = true)
}

@Composable
private fun TripPanel(
    trip: Trip,
    route: CampusRoute?,
    onSwap: () -> Unit,
    onChangeStart: () -> Unit,
    onUseHere: (() -> Unit)?,
    onClose: () -> Unit,
) {
    val strings = CampusStrings.current
    val start = trip.start
    if (start == null) {
        PanelTitle(strings.mapToDestination(trip.end.name), strings.mapPickStartHint, onClose)
        onUseHere?.let { PillButton(strings.mapStartFromHere, it, PlacePanelPadding.padding(top = 12.dp).fillMaxWidth(), primary = true) }
        return
    }
    val time = route?.let { strings.mapRouteSummary(it.minutes, it.meters) }
        ?: straightWalkText(start, trip.end, strings)
    PanelTitle(time, strings.mapTripSubtitle(start.name, trip.end.name), onClose)
    Row(PlacePanelPadding.padding(top = 12.dp).fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        PillButton(strings.mapChangeStart, onChangeStart, Modifier.weight(1f))
        PillButton(strings.mapSwapEndpoints, onSwap, Modifier.weight(1f), icon = Icons.Default.SwapVert)
    }
}

@Composable
private fun BrowsePanel(map: CampusMapData, kind: PlaceKind?, here: CampusPlace?, onKind: (PlaceKind?) -> Unit, onPick: (CampusPlace) -> Unit) {
    val strings = CampusStrings.current
    val common = CommonStrings.current
    val kinds = remember(map) { PlaceKind.entries.filter { k -> k != PlaceKind.OTHER && map.places.any { it.kind == k } } }
    AppChipTabRow(
        options = listOf("") + kinds.map { it.name },
        selected = kind?.name ?: "",
        onSelect = { name -> onKind(kinds.firstOrNull { it.name == name }) },
        label = { name -> kinds.firstOrNull { it.name == name }?.localizedLabel(strings) ?: common.all },
        containerColor = DzhzTheme.colors.card,
    )
    if (kind == null) {
        Text(strings.mapBrowseHint, PlacePanelPadding.padding(top = 8.dp), style = DzhzTheme.type.note, color = DzhzTheme.colors.muted)
        return
    }
    val places = remember(map, kind, here) {
        map.places.filter { it.kind == kind }.map { it to here?.let { me -> CampusMaps.distanceMeters(me, it) } }
            .sortedWith(compareBy<Pair<CampusPlace, Double?>>({ it.second ?: 0.0 }, { it.first.name }))
    }
    LazyColumn(Modifier.heightIn(max = 220.dp).padding(top = 4.dp)) {
        items(places) { (place, meters) -> ListRow(place.name, note = meters?.let { strings.mapStraightMeters(it.toInt()) }.orEmpty(), onClick = { onPick(place) }) }
    }
}

private fun walkText(map: CampusMapData, from: CampusPlace, to: CampusPlace, strings: CampusStringsTable): String =
    CampusRoads.route(map, from, to)?.let { strings.mapWalkMinutes(it.minutes) } ?: straightWalkText(from, to, strings)

private fun straightWalkText(from: CampusPlace, to: CampusPlace, strings: CampusStringsTable) =
    strings.mapWalkMinutesStraight(CampusMaps.walkMinutes(from, to))

private fun PlaceKind.localizedLabel(strings: CampusStringsTable): String = when (this) {
    PlaceKind.BUILDING -> strings.mapKindBuilding
    PlaceKind.CANTEEN -> strings.mapKindCanteen
    PlaceKind.LIBRARY -> strings.mapKindLibrary
    PlaceKind.DORM -> strings.mapKindDorm
    PlaceKind.GATE -> strings.mapKindGate
    PlaceKind.SPORT -> strings.mapKindSport
    PlaceKind.SHOP -> strings.mapKindShop
    PlaceKind.LANDMARK -> strings.mapKindLandmark
    PlaceKind.OTHER -> strings.mapKindOther
}

private fun campusShortLabel(campus: String, strings: CampusStringsTable): String = when (campus) {
    "兴庆校区" -> strings.campusXingqingShort // l10n-ignore
    "雁塔校区" -> strings.campusYantaShort // l10n-ignore
    "创新港校区" -> strings.campusIharbourShort // l10n-ignore
    "曲江校区" -> strings.campusQujiangShort // l10n-ignore
    "苏州校区" -> strings.campusSuzhouShort // l10n-ignore
    else -> campus.removeSuffix("校区") // l10n-ignore
}
