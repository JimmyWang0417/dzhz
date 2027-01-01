package com.xjtu.toolbox.attendance

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.currentStateAsState
import com.xjtu.toolbox.attendance.l10n.AttendanceStrings
import com.xjtu.toolbox.attendance.l10n.AttendanceStringsTable
import com.xjtu.toolbox.auth.AccountType
import com.xjtu.toolbox.error.AccountSwitchedFailure
import com.xjtu.toolbox.util.todayOnCampus
import io.github.dzhz.ui.controls.Icon
import io.github.dzhz.ui.controls.IconTile
import io.github.dzhz.ui.controls.PillButton
import io.github.dzhz.ui.controls.SoftIcons
import io.github.dzhz.ui.controls.Tag
import io.github.dzhz.ui.controls.Text
import io.github.dzhz.ui.controls.TextLink
import io.github.dzhz.ui.feedback.NoticeBar
import io.github.dzhz.ui.feedback.NoticeTone
import io.github.dzhz.ui.glass.GlassToolbarTextButton
import io.github.dzhz.ui.glass.PageScaffold
import io.github.dzhz.ui.glass.rememberReportedScrollState
import io.github.dzhz.ui.lists.ListRow
import io.github.dzhz.ui.platform.BackHandler
import io.github.dzhz.ui.surface.AppInsetColor
import io.github.dzhz.ui.surface.ContinuousRoundedShape
import io.github.dzhz.ui.surface.SolidCard
import io.github.dzhz.ui.theme.Corners
import io.github.dzhz.ui.theme.DzhzTheme
import io.github.dzhz.ui.theme.SemanticColors
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay

const val FACE_CHECK_IN_URL = "https://bk-kq.xjtu.edu.cn/studenth5/student/home"

fun faceCheckInLauncher(accountType: AccountType?, open: () -> Unit): (() -> Unit)? =
    open.takeIf { accountType == AccountType.UNDERGRADUATE }

/** 只有用户选择网页版才开放完整学生门户。课程与通用核验不会互相回退。 */
data class FaceCheckInTarget(val course: FaceCheckInCourse? = null, val web: Boolean = false)

/** 校方负责摄像头内的活体检测和本人确认。页面出现或切换课程都不启动摄像头。 */
@Composable
fun FaceCheckInContent(
    source: AttendanceSource,
    onBack: () -> Unit,
    verification: @Composable (FaceCheckInTarget, () -> Unit) -> Unit,
) {
    val strings = AttendanceStrings.current
    var target by remember(source) { mutableStateOf<FaceCheckInTarget?>(null) }
    var revision by remember(source) { mutableIntStateOf(0) }
    var selection by remember(source) { mutableStateOf<String?>(null) }
    var returned by remember(source) { mutableStateOf(false) }
    val current = target
    fun leave() {
        if (current == null) onBack()
        else if (target === current) {
            target = null
            returned = true
            revision++
        }
    }
    BackHandler(enabled = current != null, onBack = ::leave)
    PageScaffold(
        title = if (current != null && !current.web) strings.faceVerify else strings.faceTitle,
        onBack = ::leave,
        actions = {
            if (current == null) {
                GlassToolbarTextButton(strings.faceWeb, onClick = { target = FaceCheckInTarget(web = true) })
            }
        },
    ) { frame ->
        Box(Modifier.fillMaxSize().padding(top = frame.top)) {
            if (current != null) {
                key(current) { verification(current, ::leave) }
            } else key(source, revision) {
                FaceCheckInForm(
                    source, selection, returned,
                    onSelect = { selection = it },
                    refresh = { revision++ },
                    onDismiss = onBack,
                    open = { target = FaceCheckInTarget(it) },
                )
            }
        }
    }
}

private data class LocationState(
    val location: FaceCheckInLocation? = null,
    val locating: Boolean = true,
)

private suspend fun <T> runAttendanceCall(
    fallback: T,
    onAccountSwitched: () -> Unit,
    block: suspend () -> T,
): T = try {
    block()
} catch (e: CancellationException) {
    throw e
} catch (e: Exception) {
    if (e is AccountSwitchedFailure) onAccountSwitched()
    fallback
}

private suspend fun pollFaceCheckInLocation(
    source: AttendanceSource,
    selection: String?,
    onAccountSwitched: () -> Unit,
    onUpdate: (FaceCheckInLocation?) -> Unit,
) {
    while (true) {
        try {
            onUpdate(source.getFaceCheckInLocation(selection))
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            if (e is AccountSwitchedFailure) {
                onAccountSwitched()
                return
            }
            onUpdate(null)
        }
        delay(10_000)
    }
}

@Composable
private fun rememberFaceCheckInInfo(
    source: AttendanceSource,
    onAccountSwitched: () -> Unit,
): FaceCheckInInfo? {
    var info by remember { mutableStateOf<FaceCheckInInfo?>(null) }
    LaunchedEffect(source) {
        info = runAttendanceCall(FaceCheckInInfo(), onAccountSwitched) {
            source.getFaceCheckIn()
        }
    }
    return info
}

@Composable
private fun rememberLatestFaceStream(
    source: AttendanceSource,
    returned: Boolean,
    emptyLabel: String,
    onAccountSwitched: () -> Unit,
): String? {
    var latest by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(source, returned) {
        if (!returned) return@LaunchedEffect
        latest = runAttendanceCall(null, onAccountSwitched) {
            val day = todayOnCampus().toString()
            val last = source.getStreams(day, day).maxByOrNull { it.collectTime } ?: return@runAttendanceCall emptyLabel
            listOf(last.collectTime, last.location).filter(String::isNotBlank).joinToString(" · ")
        }
    }
    return latest
}

@Composable
private fun rememberFaceCheckInLocation(
    source: AttendanceSource,
    selection: String?,
    selectable: Boolean,
    foreground: Boolean,
    onAccountSwitched: () -> Unit,
): LocationState {
    var state by remember(selection) { mutableStateOf(LocationState()) }
    LaunchedEffect(source, selection, selectable, foreground) {
        if (!selectable || !foreground) {
            state = LocationState()
            return@LaunchedEffect
        }
        pollFaceCheckInLocation(source, selection, onAccountSwitched) { latest ->
            state = LocationState(location = latest, locating = false)
        }
    }
    return state
}

private fun findSelectedCourse(
    courses: List<FaceCheckInCourse>?,
    selection: String?,
): FaceCheckInCourse? {
    if (selection == null) return null
    return courses?.singleOrNull { it.courseId == selection }
}

private fun isLocationBlocked(selection: String?, location: FaceCheckInLocation?): Boolean =
    selection != null && (location == null || location.blocked)

private fun canOpenFaceCheckIn(
    foreground: Boolean,
    selectable: Boolean,
    service: Boolean?,
    blocked: Boolean,
    infoLoaded: Boolean,
): Boolean {
    if (!foreground || !selectable) return false
    if (service == false || blocked) return false
    return infoLoaded
}

@Composable
private fun FaceCheckInForm(
    source: AttendanceSource,
    selection: String?,
    returned: Boolean,
    onSelect: (String?) -> Unit,
    refresh: () -> Unit,
    onDismiss: () -> Unit,
    open: (FaceCheckInCourse?) -> Unit,
) {
    val words = AttendanceStrings.current
    val exit by rememberUpdatedState(onDismiss)
    val info = rememberFaceCheckInInfo(source) { exit() }
    val latest = rememberLatestFaceStream(source, returned, words.faceEmptyStream) { exit() }
    val courses = info?.courses
    val selected = findSelectedCourse(courses, selection)
    val selectable = selection == null || selected?.status == FaceCheckInStatus.ENABLED
    val lifecycle by LocalLifecycleOwner.current.lifecycle.currentStateAsState()
    val foreground = lifecycle.isAtLeast(Lifecycle.State.STARTED)
    val locationState = rememberFaceCheckInLocation(source, selection, selectable, foreground) { exit() }
    val service = if (selection == null) info?.serviceAvailable else info?.courseServiceAvailable
    val blocked = isLocationBlocked(selection, locationState.location)
    val canOpen = canOpenFaceCheckIn(foreground, selectable, service, blocked, info != null)
    Column(Modifier.fillMaxSize().imePadding().padding(horizontal = 16.dp)) {
        Column(
            Modifier.weight(1f).verticalScroll(rememberReportedScrollState()),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            if (returned) FaceReturnBanner(latest, words)
            FaceCameraPreview()
            FaceLocationCard(locationState, selection, selectable, blocked, refresh)
            Text(words.faceChoose, Modifier.padding(start = 4.dp), style = DzhzTheme.type.body, fontWeight = FontWeight.SemiBold)
            FaceCourseListCard(info, courses, selection, selected, onSelect)
        }
        FaceCheckInFooter(selected, selection, service, canOpen) { open(selected) }
    }
}

@Composable
private fun FaceReturnBanner(latest: String?, words: AttendanceStringsTable) {
    val text = latest?.let { listOf(words.faceLatest, it).joinToString(" · ") } ?: words.faceResult
    val title = if (latest != null) words.faceResult else null
    NoticeBar(text = text, title = title, tone = NoticeTone.Info)
}

@Composable
private fun FaceLocationCard(
    state: LocationState,
    selection: String?,
    selectable: Boolean,
    blocked: Boolean,
    onReload: () -> Unit,
) {
    val words = AttendanceStrings.current
    val colors = DzhzTheme.colors
    val semantic = SemanticColors.current
    val place = state.location
    val tint = faceLocationTint(blocked, state.locating, place, semantic.danger.foreground, semantic.success.foreground, colors.muted)
    val label = faceLocationLabel(selectable, state.locating, place, words)
    val note = faceLocationNote(place, selection, words)
    val noteColor = if (blocked) semantic.danger.foreground else colors.muted
    SolidCard(Modifier.fillMaxWidth(), padding = PaddingValues(14.dp)) {
        Row(
            Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            IconTile(SoftIcons.Pin.duo, tint, size = 40.dp)
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(words.faceLocation, style = DzhzTheme.type.note, color = colors.muted)
                Text(label, style = DzhzTheme.type.body, fontWeight = FontWeight.SemiBold)
            }
            TextLink(words.faceReload, onReload)
        }
        if (note.isNotBlank()) {
            Text(note, Modifier.padding(top = 8.dp), color = noteColor, style = DzhzTheme.type.note)
        }
    }
}

private fun faceLocationTint(
    blocked: Boolean,
    locating: Boolean,
    place: FaceCheckInLocation?,
    danger: Color,
    success: Color,
    muted: Color,
): Color = when {
    locating -> muted
    blocked -> danger
    place != null && place.classroom.isNotBlank() -> success
    else -> muted
}

private fun faceLocationLabel(
    selectable: Boolean,
    locating: Boolean,
    place: FaceCheckInLocation?,
    words: AttendanceStringsTable,
): String = when {
    !selectable -> words.faceUnknown
    locating -> words.faceLocating
    place == null -> words.faceLocationError
    else -> place.classroom.ifBlank { words.faceUnlocated }
}

private fun faceLocationNote(
    place: FaceCheckInLocation?,
    selection: String?,
    words: AttendanceStringsTable,
): String {
    if (place == null) return ""
    if (place.blocked && selection != null) return place.message.ifBlank { words.faceMismatch }
    if (selection == null && place.classroom.isBlank()) return words.faceUnknownLocation
    return place.message
}

@Composable
private fun FaceCourseListCard(
    info: FaceCheckInInfo?,
    courses: List<FaceCheckInCourse>?,
    selection: String?,
    selected: FaceCheckInCourse?,
    onSelect: (String?) -> Unit,
) {
    val words = AttendanceStrings.current
    SolidCard(Modifier.fillMaxWidth()) {
        GeneralCheckInRow(selected = selection == null, loading = info == null) { onSelect(null) }
        val list = courses.orEmpty()
        list.forEach { course ->
            FaceCourseRow(
                course = course,
                allowed = isCourseAllowed(course, list),
                isSelected = course.courseId != null && selected === course,
                onSelect = onSelect,
            )
        }
        if (info != null && list.isEmpty()) {
            EmptyCoursesNote(coursesMissing = courses == null, words = words)
        }
    }
}

@Composable
private fun GeneralCheckInRow(selected: Boolean, loading: Boolean, onClick: () -> Unit) {
    val words = AttendanceStrings.current
    val colors = DzhzTheme.colors
    ListRow(
        title = words.faceGeneral,
        modifier = selectionBackground(selected, colors.accent),
        note = if (loading) words.faceLoading else "",
        trailing = { if (selected) Icon(Icons.Default.CheckCircle, null, tint = colors.accent) },
        onClick = onClick,
    )
}

@Composable
private fun FaceCourseRow(
    course: FaceCheckInCourse,
    allowed: Boolean,
    isSelected: Boolean,
    onSelect: (String?) -> Unit,
) {
    val words = AttendanceStrings.current
    val colors = DzhzTheme.colors
    val semantic = SemanticColors.current
    val badge = faceCourseBadge(course.status, allowed, words, colors.accent, colors.muted, semantic.success.foreground)
    val id = course.courseId
    val onClick: (() -> Unit)? = if (allowed && id != null) {
        { onSelect(id) }
    } else {
        null
    }
    ListRow(
        title = course.name,
        modifier = selectionBackground(isSelected, colors.accent),
        overline = listOf(course.hours, course.classroom, course.teacher).filter(String::isNotBlank).joinToString(" · "),
        note = faceCourseNote(course, allowed, words),
        titleLines = 3,
        noteLines = 5,
        trailing = { CourseRowTrailing(badge, isSelected, colors.accent) },
        onClick = onClick,
    )
}

@Composable
private fun CourseRowTrailing(badge: Pair<String, Color>?, isSelected: Boolean, accent: Color) {
    if (isSelected) {
        Icon(Icons.Default.CheckCircle, null, tint = accent)
    } else if (badge != null) {
        Tag(badge.first, color = badge.second)
    }
}

@Composable
private fun EmptyCoursesNote(coursesMissing: Boolean, words: AttendanceStringsTable) {
    Text(
        if (coursesMissing) words.faceCoursesFailed else words.faceCoursesEmpty,
        Modifier.padding(start = 16.dp, end = 16.dp, bottom = 16.dp),
        color = DzhzTheme.colors.muted,
        style = DzhzTheme.type.small,
    )
}

private fun selectionBackground(selected: Boolean, accent: Color): Modifier =
    if (selected) Modifier.background(accent.copy(alpha = 0.08f)) else Modifier

private fun isCourseAllowed(course: FaceCheckInCourse, courses: List<FaceCheckInCourse>): Boolean {
    val id = course.courseId ?: return false
    if (course.status != FaceCheckInStatus.ENABLED) return false
    return courses.count { it.courseId == id } == 1
}

private fun faceCourseNote(
    course: FaceCheckInCourse,
    allowed: Boolean,
    words: AttendanceStringsTable,
): String = if (course.status == FaceCheckInStatus.ENABLED && !allowed) words.faceUnknown else course.note(words)

private fun faceCourseBadge(
    status: FaceCheckInStatus,
    allowed: Boolean,
    words: AttendanceStringsTable,
    accent: Color,
    muted: Color,
    success: Color,
): Pair<String, Color>? = when (status) {
    FaceCheckInStatus.ENABLED -> enabledCourseBadge(allowed, words, accent, muted)
    FaceCheckInStatus.RECORDED -> words.faceRecorded to success
    FaceCheckInStatus.ENDED -> words.faceEnded to muted
    FaceCheckInStatus.NOT_REQUIRED -> words.faceNotRequired to muted
    FaceCheckInStatus.DISABLED, FaceCheckInStatus.UNKNOWN -> null
}

private fun enabledCourseBadge(
    allowed: Boolean,
    words: AttendanceStringsTable,
    accent: Color,
    muted: Color,
): Pair<String, Color> = if (allowed) words.faceServiceReady to accent else words.faceServiceUnknown to muted

@Composable
private fun FaceCheckInFooter(
    selected: FaceCheckInCourse?,
    selection: String?,
    service: Boolean?,
    canOpen: Boolean,
    onOpen: () -> Unit,
) {
    val words = AttendanceStrings.current
    val colors = DzhzTheme.colors
    val semantic = SemanticColors.current
    SolidCard(Modifier.fillMaxWidth().padding(vertical = 12.dp), padding = PaddingValues(14.dp)) {
        Row(
            Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Text(
                selectedCourseLabel(selected, selection, words),
                Modifier.weight(1f),
                style = DzhzTheme.type.small,
                maxLines = 2,
            )
            Tag(
                serviceStatusLabel(service, words),
                color = serviceStatusColor(service, semantic.success.foreground, semantic.warning.foreground, colors.muted),
            )
        }
        PillButton(
            words.faceOpen,
            { if (canOpen) onOpen() },
            Modifier.fillMaxWidth().padding(top = 12.dp),
            primary = true,
            enabled = canOpen,
        )
    }
}

private fun selectedCourseLabel(
    selected: FaceCheckInCourse?,
    selection: String?,
    words: AttendanceStringsTable,
): String = selected?.name ?: if (selection == null) words.faceGeneral else words.faceUnknown

private fun serviceStatusLabel(service: Boolean?, words: AttendanceStringsTable): String = when (service) {
    null -> words.faceServiceUnknown
    true -> words.faceServiceReady
    false -> words.faceServiceUnavailable
}

private fun serviceStatusColor(service: Boolean?, success: Color, warning: Color, muted: Color): Color = when (service) {
    true -> success
    false -> warning
    null -> muted
}

@Composable
private fun FaceCameraPreview() {
    val words = AttendanceStrings.current
    val colors = DzhzTheme.colors
    SolidCard(Modifier.fillMaxWidth(), padding = PaddingValues(14.dp)) {
        Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Row(
                Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                IconTile(SoftIcons.Camera.duo, colors.accent, size = 44.dp)
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text(words.faceFraming, style = DzhzTheme.type.body, fontWeight = FontWeight.SemiBold)
                    Text(words.faceInstructions, color = colors.muted, style = DzhzTheme.type.note)
                }
            }
            Row(
                Modifier
                    .fillMaxWidth()
                    .clip(ContinuousRoundedShape(Corners.Block))
                    .background(AppInsetColor)
                    .padding(horizontal = 12.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                StepLabel("1", words.faceVerify, colors.accent, colors.ink)
                Text("→", color = colors.muted, style = DzhzTheme.type.note)
                StepLabel("2", words.faceFinish, colors.muted, colors.muted)
            }
        }
    }
}

@Composable
private fun StepLabel(index: String, label: String, tagColor: Color, textColor: Color) {
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        Tag(index, color = tagColor)
        Text(label, style = DzhzTheme.type.note, color = textColor)
    }
}

internal fun FaceCheckInCourse.note(strings: AttendanceStringsTable): String = buildList {
    val state = when (status) {
        FaceCheckInStatus.RECORDED -> strings.faceRecorded
        FaceCheckInStatus.NOT_REQUIRED -> strings.faceNotRequired
        FaceCheckInStatus.ENDED -> strings.faceEnded
        FaceCheckInStatus.UNKNOWN -> strings.faceUnknown
        FaceCheckInStatus.ENABLED -> strings.faceEnabled
        FaceCheckInStatus.DISABLED -> strings.faceDisabled
    }
    add(state)
    if (normalWindow.isNotBlank()) add(strings.faceNormalWindow(normalWindow))
    if (lateWindow.isNotBlank()) add(strings.faceLateWindow(lateWindow))
}.joinToString("\n")
