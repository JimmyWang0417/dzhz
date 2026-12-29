@file:OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)

package com.xjtu.toolbox.social

import com.xjtu.toolbox.community.l10n.CommunityStrings
import com.xjtu.toolbox.ui.l10n.CommonStrings

import io.github.dzhz.ui.lists.PageList
import io.github.dzhz.ui.controls.SoftIcons
import io.github.dzhz.ui.controls.Icon
import io.github.dzhz.ui.controls.AppIconButton
import io.github.dzhz.ui.overlay.DialogButtons
import io.github.dzhz.ui.lists.ListRow
import io.github.dzhz.ui.feedback.LoadingState
import io.github.dzhz.ui.fields.SendKey
import io.github.dzhz.ui.lists.SwitchPreference
import io.github.dzhz.ui.lists.SettingsCard
import io.github.dzhz.ui.lists.SmallTitle
import io.github.dzhz.ui.theme.DzhzTheme
import io.github.dzhz.ui.controls.Text
import io.github.dzhz.ui.lists.LegendItem
import io.github.dzhz.ui.lists.Legend
import io.github.dzhz.ui.media.RingPart
import io.github.dzhz.ui.media.RingChart
import io.github.dzhz.ui.media.CodePlate
import io.github.dzhz.ui.feedback.NoticeTone
import io.github.dzhz.ui.feedback.NoticeBar
import io.github.dzhz.ui.controls.Tag
import io.github.dzhz.ui.lists.SectionDivider
import io.github.dzhz.ui.surface.SolidCard
import io.github.dzhz.ui.glass.rememberReportedLazyListState
import io.github.dzhz.ui.controls.PillButton
import io.github.dzhz.ui.glass.PageScaffold


import io.github.dzhz.ui.glass.tabContentBottomPadding
import io.github.dzhz.ui.platform.BackHandler
import com.xjtu.toolbox.platform.CodeMatrix
import com.xjtu.toolbox.platform.qrCodeModules
import androidx.compose.animation.core.LinearOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.Density
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.xjtu.toolbox.ui.components.CodeMatrixView
import com.xjtu.toolbox.schedule.XjtuTime
import io.github.dzhz.ui.glass.rememberGlassTopAppBarScrollBehavior
import io.github.dzhz.ui.overlay.RoundDialog
import io.github.dzhz.ui.overlay.RoundSheet
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import io.github.dzhz.ui.fields.TextField

/**
 * 匹配交友。
 *
 * 全程离线：把自己的档案压成一张二维码给朋友扫（或者一段文字让他粘），
 * 算契合度这一步在本机完成。没有服务器、没有账号，我们一条数据都不经手——
 * 给谁看、看多少由用户自己决定，见 [MatchProfile] 的说明。
 *
 * 结果分两块：上面一个分数回答"约不约得上"，下面一串**交集**回答"我俩有什么共同点"。
 * 后者才是好玩的地方——同一栋楼擦肩而过、同一场考试、同一个老师、同一本教材，
 * 都是本机缓存里本来就有、只是从没被拿出来对过的东西。
 *
 * @param host 这一端有什么（见 [MatchHost]）
 * @param scanner 扫码那一档；`null` = 这一端没有相机 / 相册（桌面）⇒ 只留「粘一段文字」那条路
 * @param gapNote 没有相机时要说明的那一句（桌面给文案；默认 `null` ⇒ 不多一行，
 *   那两颗按钮本来就不画，见 [MatchScanner]）
 */
@Composable
fun MatchScreen(
    host: MatchHost,
    onBack: () -> Unit,
    scanner: MatchScanner? = null,
    gapNote: String? = null,
) {
    val clipboard = LocalClipboardManager.current
    val strings = CommunityStrings.current
    val scrollBehavior = rememberGlassTopAppBarScrollBehavior()

    // 名字默认空着，不拿档案里的真名：码常被截图发到群里、表白墙，真名加课表等于把人定位到教室
    var nickname by remember { mutableStateOf("") }
    var dims by remember { mutableStateOf(MatchProfile.Dimensions()) }
    var dietInput by remember { mutableStateOf("") }
    var local by remember { mutableStateOf(MatchData.Local()) }
    var loading by remember { mutableStateOf(true) }
    var loadError by remember { mutableStateOf<String?>(null) }

    var showShareSettings by remember { mutableStateOf(false) }
    var theirCode by remember { mutableStateOf("") }
    var result by remember { mutableStateOf<MatchProfile.Result?>(null) }
    var theirName by remember { mutableStateOf("") }
    var theirTimetable by remember { mutableStateOf<MatchProfile.Profile?>(null) }
    var savingFriend by remember { mutableStateOf(false) }
    var decodeError by remember { mutableStateOf<String?>(null) }

    // 全部读本地缓存，这个功能不为自己发任何请求，也不触发登录。
    // 哪个页面没逛过就没有对应的数据，那一项会禁用并说明原因。
    //
    // 读缓存这一步必须保证「一定会结束」：以前这里没有兜底，
    // MatchData.read 一旦抛异常，协程就地死掉，loading 永远是 true，
    // 用户看到的是一块空白加一条进度条——这正是「怎么选都是空的」那个现象。
    // 拿来比的学期：null = 本学期。换学期时整份本地数据重读（课、考试、教材都跟着学期走）
    var pickedTerm by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(host, pickedTerm) {
        val read = withContext(host.io) { runCatching { MatchData.read(host, pickedTerm) } }
        read.getOrNull()?.let { local = it }
        loadError = read.exceptionOrNull()?.let {
            CommunityStrings.current.matchLoadError
        }
        loading = false
    }
    val myProfile = remember(nickname, local, dietInput, dims) {
        MatchProfile.build(
            local = local,
            nickname = nickname,
            dietTags = dietInput.split(Regex("""[,，、\s]+""")).filter { it.isNotBlank() }.toSet(),
            dims = dims,
        )
    }
    val myCode = remember(myProfile) { MatchProfile.encode(myProfile) }

    fun match(raw: String) {
        val compact = raw.filterNot { it.isWhitespace() }
        val theirs = MatchProfile.decode(compact)
        when {
            theirs == null -> {
                decodeError = CommunityStrings.current.matchDecodeFailed
                result = null
            }
            // 自己跟自己算必然是满分，与其展示一个假的 100%，不如说穿。
            compact == myCode -> {
                decodeError = CommunityStrings.current.matchOwnCode
                result = null
            }
            else -> {
                decodeError = null
                theirName = theirs.nickname.ifBlank { CommunityStrings.current.matchPartnerFallback }
                theirTimetable = theirs.takeIf { it.timetable.isNotEmpty() }
                result = MatchProfile.compare(myProfile, theirs)
            }
        }
    }

    // 对方不在跟前时，让他把码截图发过来，这边选一张图就行——
    // 比让用户去别的 App 长按识别、再复制一大段文字回来靠谱得多。
    // 「怎么拿到码」这两条（相机 / 相册）都在端上，见 [MatchScanner]。
    val scope = rememberCoroutineScope()
    fun applyScan(outcome: MatchScanOutcome) {
        when {
            outcome.code.isNotEmpty() -> {
                theirCode = outcome.code
                match(outcome.code)
            }
            outcome.reason.isNotEmpty() -> {
                decodeError = outcome.reason
                result = null
            }
        }
    }

    // 玻璃顶栏（经典风格下为 null，一切照旧），用法见 ui/glass/GlassTopBar.kt
    // 扫码取景（ScannerOverlay）是相机预览，采不到像素，不做玻璃。
    Box(Modifier.fillMaxSize()) {
        PageScaffold(
            title = strings.matchTitle,
            largeTitle = strings.matchTitle,
            onBack = onBack,
            scrollBehavior = scrollBehavior,
        ) { page ->
            Box(Modifier.fillMaxSize()) {
                if (loading) {
                    io.github.dzhz.ui.feedback.LoadingState(message = null, modifier = Modifier.fillMaxSize())
                } else {
                    val listPadding = PaddingValues(
                        start = 16.dp, end = 16.dp,
                        top = page.top + 8.dp,
                        bottom = 24.dp,
                    )
                    val resultItem: @Composable () -> Unit = {
                        result?.let { r ->
                            ResultCard(
                                theirName = theirName,
                                result = r,
                                hasTimetable = theirTimetable != null,
                                onSaveFriend = { savingFriend = true },
                                onCopy = {
                                    clipboard.setText(
                                        AnnotatedString(MatchProfile.summaryText(theirName, r))
                                    )
                                },
                            )
                        }
                    }
                    // 宽屏两栏：左边交换码（我的码、对方的码），右边是匹配结果。以前整页限宽 720 居中，
                    // 结果卡要往下滚过两张码才看得到，平板横屏左右各空一大块。
                    val wide = io.github.dzhz.ui.adaptive.isWideLayout()
                    val listState = io.github.dzhz.ui.glass.rememberReportedLazyListState(scrollBehavior)
                    // 窄屏结果排在两张码下面：算出来就滚过去，不然点完「算一算」屏幕上什么都没变
                    LaunchedEffect(result) {
                        if (!wide && result != null) {
                            listState.animateScrollToItem((if (loadError != null) 1 else 0) + (if (!local.hasAnything) 1 else 0) + 2)
                        }
                    }
                    Row(
                        Modifier
                            .fillMaxSize()


                    ) {
                    PageList(
                        modifier = Modifier.then(if (wide) Modifier.width(440.dp) else Modifier.weight(1f)).fillMaxHeight(),
                        state = listState,
                        contentPadding = listPadding,
                        verticalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        loadError?.let { msg ->
                            item {
                                NoticeBar(strings.matchLoadErrorBanner, tone = NoticeTone.Warning)
                            }
                        }
                        // 一条缓存都没有时，码里只剩一个名字，出了也没用。
                        // 与其给一张"能扫但算不出东西"的码，不如先说清楚该去哪把数据攒出来。
                        if (!local.hasAnything) {
                            item {
                                SectionCard(strings.matchNoShareableTitle) {
                                    Text(
                                        strings.matchNoShareableBody,
                                        style = DzhzTheme.type.note,
                                        color = DzhzTheme.colors.muted,
                                    )
                                }
                            }
                        }
                        item {
                            MyCodeCard(
                                code = myCode,
                                sharedCount = myProfile.sharedCount,
                                onEditShare = { showShareSettings = true },
                                onCopy = { clipboard.setText(AnnotatedString(myCode)) },
                            )
                        }
                        if (gapNote != null) {
                            item { com.xjtu.toolbox.ui.components.GapNote(gapNote) }
                        }
                        item {
                            TheirCodeCard(
                                code = theirCode,
                                onCode = { theirCode = it; decodeError = null },
                                error = decodeError,
                                // 没有相机那一档时不画那两颗按钮（点了只会失败），见 [MatchScanner]。
                                onScan = scanner?.let { { scope.launch { applyScan(it.scan()) } } },
                                onPickImage = scanner?.let { { scope.launch { applyScan(it.fromImage()) } } },
                                onCompute = { match(theirCode) },
                            )
                        }
                        if (!wide && result != null) {
                            item { resultItem() }
                        }
                        item { FriendListCard(host.friendTimetables, termNames = local.termNames) }
                    }
                    if (wide) {
                        PageList(
                            modifier = Modifier.weight(1f).fillMaxHeight(),
                            contentPadding = listPadding,
                            verticalArrangement = Arrangement.spacedBy(12.dp),
                        ) {
                            if (result != null) {
                                item { resultItem() }
                            } else {
                                item {
                                    SectionCard(strings.matchWaitingTitle) {
                                        Text(
                                            strings.matchWaitingBody,
                                            style = DzhzTheme.type.note,
                                            color = DzhzTheme.colors.muted,
                                        )
                                    }
                                }
                            }
                        }
                    }
                    }
                }

                // OverlayDialog 得写在 Scaffold 的 content 里：它靠 Scaffold 提供的弹窗宿主渲染，
                // 挂在外面会注册进一个空列表，点了没反应。
                if (showShareSettings) {
                    ShareSettingsDialog(
                        local = local,
                        nickname = nickname,
                        onNickname = { nickname = it },
                        dims = dims,
                        onDims = { dims = it },
                        dietInput = dietInput,
                        onDietInput = { dietInput = it },
                        onTermPicked = { code -> pickedTerm = code.takeIf { it != local.currentTerm } },
                        onDismiss = { showShareSettings = false },
                    )
                }
                theirTimetable?.takeIf { savingFriend }?.let { theirs ->
                    SaveFriendDialog(
                        initialName = theirName.takeUnless { it == "对方" }.orEmpty(), // l10n-ignore — 匹配原始数据
                        onSave = save@{ name ->
                            host.friendTimetables.save(name, theirs.timetableTerm, theirs.timetable) ?: return@save
                            savingFriend = false
                            com.xjtu.toolbox.platform.showBriefMessage(CommunityStrings.current.matchFriendSavedToast)
                        },
                        onDismiss = { savingFriend = false },
                    )
                }
            }
        }
    }
}

// ── 交换 ─────────────────────────────────────────────────

/**
 * 二维码那一块的状态。
 *
 * 以前这里只有一个 `Bitmap?`，null 同时表示「还在画」和「画不出来」，
 * UI 把两者都渲染成进度条——于是失败和加载中长得一模一样，用户报的
 * 「怎么选都不出码」实际上是一直停在那个假的加载态上。三态之后，
 * 每一种情况都必须说出一句话，不允许再有「转圈转到天荒地老」这个分支。
 */
private sealed interface QrState {
    data object Loading : QrState

    /** [CodeMatrix] 就是格阵本身（画法见 [CodeMatrixView]）。 */
    data class Ready(val matrix: CodeMatrix) : QrState
    /** [reason] 直接显示给用户，得是一句能照着做的话。 */
    data class Failed(val reason: String) : QrState
}

/**
 * 我的码：一张二维码 + 一段文字兜底。
 *
 * 二维码只在扫得动的长度里给。密到 [MatchProfile.CODE_MAX_SCANNABLE] 以上的码摆出来，
 * 只会让两个人举着手机对半天——那时候不如直说"少开几项，或者复制文字"。
 */
@Composable
private fun MyCodeCard(
    code: String,
    sharedCount: Int,
    onEditShare: () -> Unit,
    onCopy: () -> Unit,
) {
    val strings = CommunityStrings.current
    val state by produceState<QrState>(QrState.Loading, code) {
        // 换了维度就先回到加载态：produceState 不会自己把 value 复位，
        // 不显式写一次的话，新码没画出来之前显示的还是上一张旧码。
        value = QrState.Loading
        value = when {
            // 正常不会走到：encode 至少会带版本号。但空串喂给 zxing 是直接抛异常，
            // 与其让它炸在协程里变成永远的加载态，不如在这说清楚。
            code.isEmpty() ->
                QrState.Failed(CommunityStrings.current.matchEmptyCodeError)

            code.length > MatchProfile.CODE_MAX_SCANNABLE ->
                QrState.Failed(CommunityStrings.current.matchCodeTooLong(code.length))

            else -> withContext(Dispatchers.Default) { qrCodeModules(code) }
                ?.let { QrState.Ready(it) }
                ?: QrState.Failed(CommunityStrings.current.matchQrFailed)
        }
    }

    SectionCard(strings.matchMyCode) {
        when (val s = state) {
            is QrState.Loading -> Box(Modifier.fillMaxWidth(), Alignment.Center) {
                Box(Modifier.size(232.dp), Alignment.Center) { LoadingState(message = null, compact = true) }
            }

            is QrState.Ready -> {
                Box(Modifier.fillMaxWidth(), Alignment.Center) {
                    CodePlate(s.matrix, Modifier.size(252.dp)) { CodeMatrixView(matrix = s.matrix, quietZoneModules = 1, modifier = Modifier.size(212.dp)) }
                }
                Spacer(Modifier.height(10.dp))
                Text(
                    if (code.length <= MatchProfile.CODE_COMFORTABLE) strings.matchQrComfortableHint
                    else strings.matchQrDenseHint,
                    style = DzhzTheme.type.note,
                    color = DzhzTheme.colors.muted,
                    modifier = Modifier.fillMaxWidth(),
                    textAlign = TextAlign.Center,
                )
            }

            is QrState.Failed -> Text(
                s.reason,
                style = DzhzTheme.type.note,
                color = DzhzTheme.colors.danger,
            )
        }

        Spacer(Modifier.height(14.dp))
        // 一项没开时码里只有个名字，对方算不出任何东西；太长了扫不出来，也在这里说
        ListRow(
            if (sharedCount == 0) strings.matchShareNothing else strings.matchShareCount(sharedCount),
            note = if (code.length > MatchProfile.CODE_COMFORTABLE) strings.matchCodeDenseHint else "",
            chevron = true, contentPadding = PaddingValues(0.dp), onClick = onEditShare,
        )
        Spacer(Modifier.height(8.dp))
        // 这一端出不了码时复制出来是空串（wasmJs）⇒ 那一颗就禁用，别让人复制一段空文本再去问为什么。
        PillButton(
            text = strings.matchCopyText,
            onClick = onCopy,
            enabled = code.isNotEmpty(),
            modifier = Modifier.fillMaxWidth(),
        )
    }
}

@Composable
private fun TheirCodeCard(
    code: String,
    onCode: (String) -> Unit,
    error: String?,
    /** `null` = 这一端没有相机 / 相册（桌面）⇒ 取码那两颗按钮不画。 */
    onScan: (() -> Unit)?,
    onPickImage: (() -> Unit)?,
    onCompute: () -> Unit,
) {
    val strings = CommunityStrings.current
    SectionCard(strings.matchTheirCode) {
        // 两种取码并排：都是「拿到对方的码」，竖着叠三颗整宽按钮看不出主次
        if (onScan != null || onPickImage != null) {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                if (onScan != null) {
                    PillButton(
                        text = strings.matchScanQr,
                        onClick = onScan,
                        modifier = Modifier.weight(1f),
                        primary = true,
                    )
                }
                if (onPickImage != null) {
                    PillButton(
                        text = strings.matchPickImage,
                        onClick = onPickImage,
                        modifier = Modifier.weight(1f),
                        primary = true, tonal = true,
                    )
                }
            }
            Spacer(Modifier.height(14.dp))
        }
        if (onScan == null && onPickImage == null) {
            // 如实说明：这一端没有相机，也没有相册（桌面）。**不画**两颗点了只会失败的按钮，
            // 但也不能让人以为"这功能只能粘文字"是这个页面本来的样子。
            Text(
                strings.matchScanUnsupported,
                style = DzhzTheme.type.note,
                color = DzhzTheme.colors.muted,
            )
            Spacer(Modifier.height(14.dp))
        } else {
            Row(verticalAlignment = Alignment.CenterVertically) {
                SectionDivider(0.dp, 0.dp, Modifier.weight(1f))
                Text(
                    strings.matchOrPasteText,
                    style = DzhzTheme.type.note,
                    color = DzhzTheme.colors.muted,
                )
                SectionDivider(0.dp, 0.dp, Modifier.weight(1f))
            }
            Spacer(Modifier.height(10.dp))
        }
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            TextField(value = code, onValueChange = onCode, label = strings.matchPastePlaceholder, modifier = Modifier.weight(1f), singleLine = true)
            SendKey(onCompute, enabled = code.isNotBlank(), label = strings.matchStartCompute)
        }
        error?.let { Text(it, Modifier.padding(top = 6.dp), style = DzhzTheme.type.note, color = DzhzTheme.colors.danger) }
    }
}

// ── 分享哪些 ──────────────────────────────────────────────

/**
 * 分享项开关。
 *
 * 摆在弹窗里而不是页面上：十来个开关铺开占掉整整一屏，而这些开关多数人只在
 * 第一次用的时候动一动，之后每次进来想看的是码和结果。
 */
@Composable
private fun ShareSettingsDialog(
    local: MatchData.Local,
    nickname: String,
    onNickname: (String) -> Unit,
    dims: MatchProfile.Dimensions,
    onDims: (MatchProfile.Dimensions) -> Unit,
    dietInput: String,
    onDietInput: (String) -> Unit,
    onTermPicked: (String) -> Unit,
    onDismiss: () -> Unit,
) {
    val strings = CommunityStrings.current
    val hasSchedule = local.courses.isNotEmpty()
    val termLabel = local.term?.let { t ->
        (local.termNames[t] ?: t) + if (t == local.currentTerm) strings.matchCurrentTermSuffix else ""
    } ?: strings.matchCurrentTerm
    val hasBuildings = hasSchedule && local.courses.any { MatchProfile.buildingOf(it.location) != null }
    val hasTeachers = local.courses.any { it.teacher.isNotBlank() }
    val noSchedule = strings.matchNoSchedule
    // 那两维的数据源只有 Android 有（学工档案 / 校园卡消费）⇒ 桌面上的说法与"没逛过那个页面"不同。
    val noDining = strings.matchNoDining
    val noIdentity = strings.matchNoIdentity

    val pageVisible = io.github.dzhz.ui.page.LocalPageVisible.current
    BackHandler(enabled = pageVisible.value, onBack = onDismiss)
    RoundSheet(
        halfFirst = false,
        show = true,
        title = strings.matchShareSettingsTitle,
        summary = strings.matchShareSettingsSummary,
        onDismissRequest = onDismiss, sideMargin = 0.dp,
    ) {
        Column {
            Column(
                Modifier
                    .weight(1f, fill = false)
                    .verticalScroll(rememberScrollState()).tabContentBottomPadding()
            ) {
                TextField(
                    value = nickname,
                    onValueChange = onNickname,
                    label = strings.matchNicknameLabel,
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp),
                    singleLine = true,
                )

                SmallTitle(strings.matchGroupCourses)
                SettingsCard {
                // 拿哪个学期来比：默认本学期；想和老同学对一对以前的课表，可以换成历史学期。
                // 只列本地有课表缓存的学期（在日程页翻到过的才有）。
                if (local.availableTerms.size > 1) {
                    io.github.dzhz.ui.overlay.AppDropdownPreference(
                        title = strings.matchTermLabel,
                        summary = termLabel,
                        items = local.availableTerms.map {
                            com.xjtu.toolbox.schedule.compactTermName(local.termNames[it] ?: it) + if (it == local.currentTerm) strings.matchCurrentTermSuffix else ""
                        },
                        selectedIndex = local.availableTerms.indexOf(local.term).coerceAtLeast(0),
                        onSelectedIndexChange = { onTermPicked(local.availableTerms[it]) },
                    )
                }
                DimRow(
                    strings.matchDimFreeTime,
                    if (hasSchedule) strings.matchDimFreeTimeSummary(local.termNames[local.term] ?: strings.matchCurrentTerm, local.courses.size) else noSchedule,
                    dims.schedule, hasSchedule,
                ) { onDims(dims.copy(schedule = it)) }
                DimRow(
                    strings.matchDimCourses,
                    if (hasSchedule) strings.matchDimCoursesSummary else noSchedule,
                    dims.sameCourses, hasSchedule,
                ) { onDims(dims.copy(sameCourses = it)) }
                DimRow(
                    strings.matchDimBuildings,
                    if (hasBuildings) strings.matchDimBuildingsSummary else strings.matchDimNoBuildings,
                    dims.buildings, hasBuildings,
                ) { onDims(dims.copy(buildings = it)) }
                DimRow(
                    strings.matchDimTeachers,
                    if (hasTeachers) strings.matchDimTeachersSummary else strings.matchDimNoTeachers,
                    dims.teachers, hasTeachers,
                ) { onDims(dims.copy(teachers = it)) }
                DimRow(
                    strings.matchDimTimetable,
                    if (hasSchedule) strings.matchDimTimetableSummary else noSchedule,
                    dims.timetable, hasSchedule,
                ) { onDims(dims.copy(timetable = it)) }
                DimRow(
                    strings.matchDimPastCourses,
                    if (local.pastCourseCodes.isEmpty()) strings.matchDimOnlyOneTerm
                    else strings.matchDimPastCoursesSummary(local.pastTermCount, local.pastCourseCodes.size),
                    dims.pastCourses, local.pastCourseCodes.isNotEmpty(),
                ) { onDims(dims.copy(pastCourses = it)) }
                DimRow(
                    strings.matchDimExams,
                    if (local.exams.isEmpty()) strings.matchDimNoExams
                    else strings.matchDimExamsSummary(local.exams.size),
                    dims.exams, local.exams.isNotEmpty(),
                ) { onDims(dims.copy(exams = it)) }
                DimRow(
                    strings.matchDimTextbooks,
                    if (local.textbooks.isEmpty()) strings.matchDimNoTextbooks
                    else strings.matchDimTextbooksSummary(local.textbooks.size),
                    dims.textbooks, local.textbooks.isNotEmpty(),
                ) { onDims(dims.copy(textbooks = it)) }

                }
                SmallTitle(strings.matchGroupDining)
                SettingsCard {
                DimRow(
                    strings.matchDimDiningHours,
                    if (local.diningHourCounts.isEmpty()) noDining
                    else strings.matchDimDiningHoursSummary,
                    dims.diningHours, local.diningHourCounts.isNotEmpty(),
                ) { onDims(dims.copy(diningHours = it)) }
                DimRow(
                    strings.matchDimCanteens,
                    if (local.canteens.isEmpty()) noDining
                    else strings.matchDimCanteensSummary(local.canteens.joinToString(strings.listSeparator)),
                    dims.canteens, local.canteens.isNotEmpty(),
                ) { onDims(dims.copy(canteens = it)) }
                DimRow(strings.matchDimDietTags, strings.matchDimDietTagsSummary, dims.dietTags, true) {
                    onDims(dims.copy(dietTags = it))
                }
                if (dims.dietTags) {
                    TextField(
                        value = dietInput,
                        onValueChange = onDietInput,
                        label = strings.matchDietTagsPlaceholder,
                        modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp),
                        singleLine = true,
                    )
                }

                }
                SmallTitle(strings.matchGroupIdentity)
                SettingsCard {
                DimRow(
                    strings.matchDimIdentity,
                    if (local.identity == null) noIdentity
                    else strings.matchDimIdentitySummary,
                    dims.identity, local.identity != null,
                ) { onDims(dims.copy(identity = it)) }
                }
            }
            Spacer(Modifier.height(16.dp))
            PillButton(
                text = strings.doneAction,
                onClick = onDismiss,
                modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp),
                primary = true,
            )
        }
    }
}

@Composable
private fun DimRow(title: String, summary: String, checked: Boolean, enabled: Boolean, onChange: (Boolean) -> Unit) =
    // 没数据的项禁用而不是藏起来：让人知道这一项存在，以及为什么现在用不了。
    SwitchPreference(title, checked && enabled, onChange, summary = summary, enabled = enabled)

// ── 结果 ─────────────────────────────────────────────────

@Composable
private fun ResultCard(
    theirName: String,
    result: MatchProfile.Result,
    /** 对方码里带了完整课表，可以存成好友课表。 */
    hasTimetable: Boolean,
    onSaveFriend: () -> Unit,
    onCopy: () -> Unit,
) {
    val strings = CommunityStrings.current
    SolidCard(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp)) {
            if (result.empty) {
                Text(strings.matchWithPartner(theirName), style = DzhzTheme.type.title, fontWeight = FontWeight.Bold)
                Spacer(Modifier.height(8.dp))
                Text(
                    if (result.commonDims == 0) {
                        strings.matchNoCommonDims
                    } else {
                        strings.matchNoOverlap
                    },
                    style = DzhzTheme.type.small,
                    color = DzhzTheme.colors.muted,
                )
                // 同级、同专业、老乡这类身份信息不打分，但也是实打实的交集，没分数时照样列出来
                result.notes.forEach { note ->
                    Spacer(Modifier.height(6.dp))
                    Text(note, style = DzhzTheme.type.small)
                }
                result.blocker?.let {
                    Spacer(Modifier.height(6.dp))
                    Text(it, style = DzhzTheme.type.note, color = DzhzTheme.colors.muted)
                }
                Spacer(Modifier.height(12.dp))
                FriendTimetableAction(hasTimetable, onSaveFriend)
                return@Column
            }

            if (result.scored) {
                ScoreRing(result.overall, result.verdict, theirName)
            } else {
                // 双方都没分享课表时没有分数可给。硬画一个 0 分的圆环等于说"你俩不合"，
                // 而实际情况只是没得比——下面的交集照常展示。
                Text(strings.matchOverlapWithPartner(theirName), style = DzhzTheme.type.title, fontWeight = FontWeight.Bold)
                Spacer(Modifier.height(4.dp))
                Text(
                    strings.matchCannotScore,
                    style = DzhzTheme.type.note,
                    color = DzhzTheme.colors.muted,
                )
            }

            // 校区不同先摆最上面：共同空闲再高也约不上，这时百分比是误导。
            result.blocker?.let { b ->
                Spacer(Modifier.height(12.dp))
                NoticeBar(b, tone = NoticeTone.Danger)
            }

            if (result.notes.isNotEmpty()) {
                Spacer(Modifier.height(10.dp))
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    result.notes.forEach { TagChip(it, accent = true) }
                }
            }

            if (result.discoveries.isNotEmpty()) {
                Spacer(Modifier.height(16.dp))
                Text(strings.matchDiscoveriesTitle, style = DzhzTheme.type.small, fontWeight = FontWeight.Bold)
                Spacer(Modifier.height(2.dp))
                Text(
                    strings.matchNotScoredNote,
                    style = DzhzTheme.type.note,
                    color = DzhzTheme.colors.muted,
                )
                Spacer(Modifier.height(6.dp))
                result.discoveries.forEachIndexed { i, d -> DiscoveryRow(d, i) }
            }

            result.overlapGrid?.let { grid ->
                Spacer(Modifier.height(16.dp))
                Text(strings.matchWhenToMeet, style = DzhzTheme.type.small, fontWeight = FontWeight.Bold)
                Spacer(Modifier.height(8.dp))
                OverlapGrid(grid)
                Spacer(Modifier.height(8.dp))
                GridLegend(hasEncounters = result.encounters.isNotEmpty())
                Spacer(Modifier.height(10.dp))
                if (result.freeBlocks.isEmpty()) {
                    Text(
                        strings.matchNoWeekdayFreeBlocks,
                        style = DzhzTheme.type.note,
                        color = DzhzTheme.colors.muted,
                    )
                } else {
                    result.freeBlocks.take(3).forEach { FreeBlockRow(it) }
                }
            }

            if (result.facets.isNotEmpty()) {
                Spacer(Modifier.height(16.dp))
                Text(strings.matchScoreBreakdown, style = DzhzTheme.type.small, fontWeight = FontWeight.Bold)
                Spacer(Modifier.height(4.dp))
                result.facets.forEachIndexed { index, f -> FacetBar(f, index) }
                Spacer(Modifier.height(6.dp))
                Text(
                    // 说清这个数是怎么来的。只对双方都开的项算，
                    // 否则"对方注重隐私"会被读成"你俩不合"。
                    strings.matchScoreBreakdownNote,
                    style = DzhzTheme.type.note,
                    color = DzhzTheme.colors.muted,
                )
            }

            Spacer(Modifier.height(12.dp))
            FriendTimetableAction(hasTimetable, onSaveFriend)
            PillButton(
                text = strings.matchCopyResult,
                onClick = onCopy,
                modifier = Modifier.fillMaxWidth(),
                primary = true, tonal = true,
            )
        }
    }
}

/** 结果卡底部：对方带了完整课表就能存，没带就说清怎么让他带上。 */
@Composable
private fun FriendTimetableAction(hasTimetable: Boolean, onSave: () -> Unit) {
    val strings = CommunityStrings.current
    if (hasTimetable) {
        PillButton(
            text = strings.matchSaveFriendTimetable,
            onClick = onSave,
            modifier = Modifier.fillMaxWidth(),
            primary = true, tonal = true,
        )
        Spacer(Modifier.height(8.dp))
    } else {
        Text(
            strings.matchSaveFriendHint,
            style = DzhzTheme.type.note,
            color = DzhzTheme.colors.muted,
        )
        Spacer(Modifier.height(8.dp))
    }
}

@Composable
private fun SaveFriendDialog(initialName: String, onSave: (String) -> Unit, onDismiss: () -> Unit) {
    val strings = CommunityStrings.current
    var name by remember { mutableStateOf(initialName) }
    val pageVisible = io.github.dzhz.ui.page.LocalPageVisible.current
    BackHandler(enabled = pageVisible.value, onBack = onDismiss)
    RoundDialog(
        show = true,
        title = strings.matchSaveFriendTimetable,
        summary = strings.matchSaveFriendSummary,
        onDismissRequest = onDismiss,
    ) {
        Column {
            TextField(
                value = name,
                onValueChange = { name = it.take(12) },
                label = strings.matchFriendRemarkLabel,
                modifier = Modifier.fillMaxWidth(),
                singleLine = true,
            )
            Spacer(Modifier.height(16.dp))
            PillButton(
                text = strings.matchSaveAction,
                onClick = { onSave(name.trim()) },
                enabled = name.isNotBlank(),
                modifier = Modifier.fillMaxWidth(),
                primary = true,
            )
        }
    }
}

/** 已存的好友课表。没有就不占位置。 */
@Composable
private fun FriendListCard(store: FriendTimetables, termNames: Map<String, String>) {
    val friends = remember(store, store.revision) { store.all() }
    val strings = CommunityStrings.current
    val common = CommonStrings.current
    if (friends.isEmpty()) return
    SectionCard(strings.matchFriendListTitle) {
        Text(
            strings.matchFriendListHint,
            style = DzhzTheme.type.note,
            color = DzhzTheme.colors.muted,
        )
        Spacer(Modifier.height(6.dp))
        var deleting by remember { mutableStateOf<FriendTimetable?>(null) }
        friends.forEach { f ->
            ListRow(
                f.name, note = strings.matchFriendMeta(termNames[f.term] ?: f.term.ifBlank { strings.matchUnknownTerm }, f.courses.size), contentPadding = PaddingValues(vertical = 8.dp),
                trailing = { AppIconButton({ deleting = f }, danger = true) { Icon(SoftIcons.Trash.outline, strings.matchDeleteFriendDesc(f.name), Modifier.size(20.dp)) } },
            )
        }
        RoundDialog(deleting, { deleting = null }, title = { CommunityStrings.current.matchDeleteFriendTitle(it.name) }, summary = { CommunityStrings.current.matchDeleteIrreversible }) { f ->
            DialogButtons(CommunityStrings.current.actionDelete, { store.delete(f.id); deleting = null }, cancel = CommunityStrings.current.cancel, onCancel = { deleting = null }, danger = true)
        }
    }
}

/** 一条交集。标题一行，具体名字排成胶囊。 */
@Composable
private fun DiscoveryRow(d: MatchProfile.Discovery, index: Int) {
    val strings = CommunityStrings.current
    val entrance = rememberStaggeredEntrance(d.title, index, durationMillis = 360)
    Column(Modifier.fillMaxWidth().padding(vertical = 5.dp).graphicsLayer { alpha = entrance.value }) {
        Text("${d.emoji}  ${d.title}", style = DzhzTheme.type.small, fontWeight = FontWeight.Medium)
        if (d.items.isNotEmpty()) {
            Spacer(Modifier.height(4.dp))
            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                d.items.take(8).forEach { TagChip(it) }
                if (d.items.size > 8) TagChip(strings.matchMoreItems(d.items.size - 8))
            }
        }
    }
}

/** 大圆环。数字从 0 扫到分数，是这个页面唯一一处"发生了什么"的动效。 */
@Composable
private fun ScoreRing(score: Int, verdict: String, theirName: String) {
    val strings = CommunityStrings.current
    Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally) {
        RingChart(
            listOf(RingPart(score.toFloat(), DzhzTheme.colors.accent)), description = strings.matchScoreDesc(score), total = 100f,
            title = strings.matchScoreUnit, format = { "${it.toInt()}" }, size = 148.dp,
        )
        Spacer(Modifier.height(8.dp))
        Text(verdict, style = DzhzTheme.type.title, fontWeight = FontWeight.Bold)
        Text(
            strings.matchWithPartner(theirName),
            style = DzhzTheme.type.note,
            color = DzhzTheme.colors.muted,
        )
    }
}

/** 同一栋楼：另起一个色相（与空闲教室「使用中」同系的暖橙，和主色蓝在色盲下也分得开，深浅两色模式都过了校验）。 */
private val SAME_BUILDING_COLOR = Color(0xFFC8731F)

/** 网格四档的颜色：深浅是同一主色的三档（都空 > 一个人空 > 都有课），同一栋楼单独一个色相。 */
private class GridColors(val both: Color, val one: Color, val same: Color, val none: Color) {
    fun of(cell: Char) = when (cell) {
        MatchProfile.Cell.BOTH_FREE -> both
        MatchProfile.Cell.ONE_FREE -> one
        MatchProfile.Cell.SAME_BUILDING -> same
        else -> none
    }
}

@Composable
private fun gridColors(): GridColors {
    val primary = DzhzTheme.colors.accent
    return GridColors(primary, primary.copy(alpha = 0.22f), SAME_BUILDING_COLOR, DzhzTheme.colors.ink.copy(alpha = 0.06f))
}

private fun cellMeaning(cell: Char): String {
    val strings = CommunityStrings.current
    return when (cell) {
        MatchProfile.Cell.BOTH_FREE -> strings.matchCellBothFree
        MatchProfile.Cell.ONE_FREE -> strings.matchCellOneFree
        MatchProfile.Cell.SAME_BUILDING -> strings.matchCellSameBuilding
        else -> strings.matchCellBothBusy
    }
}

/** 网格几何（px）：上午 / 下午 / 晚上之间、工作日与周末之间各多留一道缝，点击和绘制共用。 */
private class GridGeometry(width: Float, density: Density) {
    val label = with(density) { 18.dp.toPx() }
    val header = with(density) { 18.dp.toPx() }
    val gap = with(density) { 3.dp.toPx() }
    val split = with(density) { 5.dp.toPx() }
    val corner = with(density) { 3.dp.toPx() }
    val cellW = (width - label - gap * (MatchProfile.DAYS - 1) - split) / MatchProfile.DAYS
    val cellH = cellW / 1.6f
    val height = header + cellH * MatchProfile.SECTIONS + gap * (MatchProfile.SECTIONS - 1) + split * 2

    fun x(day: Int) = label + day * (cellW + gap) + if (day >= MatchProfile.WEEKDAYS) split else 0f

    /** [section] 从 0 起；第 5、9 节前各是一段新的（下午、晚上）。 */
    fun y(section: Int) = header + section * (cellH + gap) +
        split * ((if (section >= 4) 1 else 0) + (if (section >= 8) 1 else 0))

    fun hit(at: Offset): Pair<Int, Int>? {
        val day = (0 until MatchProfile.DAYS).firstOrNull { at.x >= x(it) - gap && at.x < x(it) + cellW + gap } ?: return null
        val section = (0 until MatchProfile.SECTIONS).firstOrNull { at.y >= y(it) - gap && at.y < y(it) + cellH + gap } ?: return null
        return day to section
    }
}

/**
 * 7 列 × 11 节的叠加网格，一张 Canvas 画完。点一格，下面说清是哪天哪节、什么情况——
 * 颜色不是唯一的说法，色弱或看不清那几档时照样读得出。
 */
@Composable
private fun OverlapGrid(grid: String) {
    val colors = gridColors()
    val strings = CommunityStrings.current
    val labelStyle = DzhzTheme.type.note.copy(color = DzhzTheme.colors.muted)
    val ring = DzhzTheme.colors.ink
    val measurer = rememberTextMeasurer()
    val density = LocalDensity.current
    var picked by remember(grid) { mutableStateOf<Pair<Int, Int>?>(null) }

    Column(Modifier.fillMaxWidth()) {
        BoxWithConstraints(Modifier.fillMaxWidth()) {
            val geometry = remember(constraints.maxWidth, density) { GridGeometry(constraints.maxWidth.toFloat(), density) }
            Canvas(
                Modifier
                    .fillMaxWidth()
                    .height(with(density) { geometry.height.toDp() })
                    .pointerInput(geometry) {
                        detectTapGestures { at ->
                            val hit = geometry.hit(at)
                            picked = if (hit == picked) null else hit
                        }
                    },
            ) {
                MatchProfile.DAY_NAMES.forEachIndexed { day, name ->
                    val text = measurer.measure(name.removePrefix(strings.weekdayShortPrefix), labelStyle)
                    drawText(text, topLeft = Offset(geometry.x(day) + (geometry.cellW - text.size.width) / 2, 0f))
                }
                for (section in 0 until MatchProfile.SECTIONS) {
                    val y = geometry.y(section)
                    val text = measurer.measure("${section + 1}", labelStyle)
                    drawText(
                        text,
                        topLeft = Offset((geometry.label - text.size.width) / 2, y + (geometry.cellH - text.size.height) / 2),
                    )
                    for (day in 0 until MatchProfile.DAYS) {
                        drawRoundRect(
                            color = colors.of(grid[day * MatchProfile.SECTIONS + section]),
                            topLeft = Offset(geometry.x(day), y),
                            size = Size(geometry.cellW, geometry.cellH),
                            cornerRadius = CornerRadius(geometry.corner),
                        )
                    }
                }
                picked?.let { (day, section) ->
                    val stroke = 2.dp.toPx()
                    drawRoundRect(
                        color = ring,
                        topLeft = Offset(geometry.x(day) - stroke / 2, geometry.y(section) - stroke / 2),
                        size = Size(geometry.cellW + stroke, geometry.cellH + stroke),
                        cornerRadius = CornerRadius(geometry.corner + stroke / 2),
                        style = Stroke(width = stroke),
                    )
                }
            }
        }
        Spacer(Modifier.height(6.dp))
        Text(
            picked?.let { (day, section) ->
                "${MatchProfile.DAY_NAMES[day]} ${strings.matchPeriodLabel(section + 1)} · " +
                    "${XjtuTime.getTimeRangeStr(section + 1, section + 1)} · " +
                    cellMeaning(grid[day * MatchProfile.SECTIONS + section])
            } ?: strings.matchTapCellHint,
            style = DzhzTheme.type.note,
            color = if (picked != null) DzhzTheme.colors.ink else DzhzTheme.colors.muted,
        )
    }
}

@Composable
private fun GridLegend(hasEncounters: Boolean) {
    val colors = gridColors()
    val strings = CommunityStrings.current
    Legend(
        listOfNotNull(
            LegendItem(strings.matchLegendBothFree, colors.both), LegendItem(strings.matchLegendOneFree, colors.one), LegendItem(strings.matchLegendSameBuilding, colors.same).takeIf { hasEncounters }, LegendItem(strings.matchLegendBothBusy, colors.none),
        ),
    )
}

@Composable
private fun FreeBlockRow(block: MatchProfile.FreeBlock) {
    val strings = CommunityStrings.current
    Row(
        Modifier.fillMaxWidth().padding(vertical = 3.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Tag(MatchProfile.DAY_NAMES[block.day])
        Spacer(Modifier.width(8.dp))
        Column(Modifier.weight(1f)) {
            Text(
                strings.matchFreeBlockPeriods(block.from, block.to, block.length),
                style = DzhzTheme.type.note,
            )
            Text(
                XjtuTime.getTimeRangeStr(block.from, block.to),
                style = DzhzTheme.type.note,
                color = DzhzTheme.colors.muted,
            )
        }
    }
}

/**
 * 进场：逐条错开淡入，只动透明度，不撑高度——撑高度会让结果卡一路往下顶，列表跟着跳。
 * 进度在绘制阶段读，动画期间不重组。
 */
@Composable
private fun rememberStaggeredEntrance(key: Any, index: Int, durationMillis: Int = 600): androidx.compose.runtime.State<Float> {
    val progress = remember(key) { androidx.compose.animation.core.Animatable(0f) }
    LaunchedEffect(key) {
        progress.animateTo(1f, tween(durationMillis, delayMillis = 70 * index, easing = LinearOutSlowInEasing))
    }
    return progress.asState()
}

/** 分项条：条长就是分数，一律主色；百分比用正文色，颜色不重复表达同一件事。 */
@Composable
private fun FacetBar(facet: MatchProfile.Facet, index: Int) {
    val entrance = rememberStaggeredEntrance(facet.label to facet.score, index)
    val bar = DzhzTheme.colors.accent
    val track = DzhzTheme.colors.ink.copy(alpha = 0.08f)

    Column(Modifier.fillMaxWidth().padding(vertical = 5.dp).graphicsLayer { alpha = entrance.value }) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("${facet.emoji}  ${facet.label}", style = DzhzTheme.type.small)
            Spacer(Modifier.weight(1f))
            Text("${facet.score}%", style = DzhzTheme.type.small, fontWeight = FontWeight.Bold)
        }
        Spacer(Modifier.height(4.dp))
        Canvas(Modifier.fillMaxWidth().height(6.dp)) {
            val radius = CornerRadius(size.height / 2)
            drawRoundRect(track, cornerRadius = radius)
            val width = size.width * facet.score / 100f * entrance.value
            if (width > 0f) drawRoundRect(bar, size = Size(width, size.height), cornerRadius = radius)
        }
        Spacer(Modifier.height(4.dp))
        Text(
            facet.detail,
            style = DzhzTheme.type.note,
            color = DzhzTheme.colors.muted,
        )
    }
}

@Composable
private fun TagChip(label: String, accent: Boolean = false) {
    Tag(label)
}

@Composable
private fun SectionCard(title: String, content: @Composable ColumnScope.() -> Unit) {
    SolidCard(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp)) {
            Text(title, style = DzhzTheme.type.title, fontWeight = FontWeight.Bold)
            Spacer(Modifier.height(8.dp))
            content()
        }
    }
}
