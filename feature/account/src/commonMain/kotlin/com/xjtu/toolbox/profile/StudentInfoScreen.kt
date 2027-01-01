package com.xjtu.toolbox.profile

import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Call
import androidx.compose.material.icons.filled.Lock
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.key
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.xjtu.toolbox.account.l10n.AccountStrings
import com.xjtu.toolbox.hello.HelloProfile
import com.xjtu.toolbox.platform.rememberCopyText
import com.xjtu.toolbox.platform.rememberPhoneDialer
import com.xjtu.toolbox.ui.PrivateThings
import com.xjtu.toolbox.util.toDialableTels
import com.xjtu.toolbox.util.withXianAreaCode
import io.github.dzhz.ui.controls.Avatar
import io.github.dzhz.ui.controls.Icon
import io.github.dzhz.ui.controls.PillButton
import io.github.dzhz.ui.controls.Tag
import io.github.dzhz.ui.controls.Text
import io.github.dzhz.ui.feedback.ErrorState
import io.github.dzhz.ui.feedback.LoadingState
import io.github.dzhz.ui.feedback.NoticeBar
import io.github.dzhz.ui.feedback.NoticeTone
import io.github.dzhz.ui.feedback.ProgressLine
import io.github.dzhz.ui.feedback.overScrollVertical
import io.github.dzhz.ui.glass.GlassTopAppBar
import io.github.dzhz.ui.glass.glassSource
import io.github.dzhz.ui.glass.glassTop
import io.github.dzhz.ui.glass.rememberGlassTopAppBarScrollBehavior
import io.github.dzhz.ui.glass.rememberPageGlass
import io.github.dzhz.ui.glass.rememberReportedScrollState
import io.github.dzhz.ui.input.copyOnLongPress
import io.github.dzhz.ui.lists.FieldRow
import io.github.dzhz.ui.motion.enterOnce
import io.github.dzhz.ui.nav.RecedingBody
import io.github.dzhz.ui.overlay.AppDropdownMenu
import io.github.dzhz.ui.page.AppPageScaffold
import io.github.dzhz.ui.surface.AppInsetColor
import io.github.dzhz.ui.surface.SolidCard
import io.github.dzhz.ui.theme.Corners
import io.github.dzhz.ui.theme.DzhzTheme
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * 学工档案取数失败原因分类，用于展示对应提示。
 */
enum class StudentInfoError {
    VERIFICATION_REQUIRED,
    AUTH_EXPIRED,
    UNAVAILABLE,
}

/**
 * 敏感字段展开前的系统锁屏验证结果。
 */
enum class StudentInfoVerifyResult {
    VERIFIED,
    MISSING,
    DENIED,
}

/**
 * 个人档案页（#857）。两个来源合成一份：hello.xjtu.edu.cn 给身份与老师，学工系统「基本信息」给其余字段（#721）。
 * 同一个值两边都有时以 hello 为准，学工那条不再重复列出。
 *
 * 学工字段分三级：公开直接显示；个人打码、点开看全；敏感要系统验证、60 秒自动隐藏、显示期间禁止截图。
 * 落盘的只有公开级（打开先显示、没网也能看），个人与敏感级每次现取、只活在内存里。
 */
@Composable
fun StudentInfoScreen(
    accountId: String,
    initialProfile: HelloProfile?,
    loadProfile: suspend () -> HelloProfile?,
    cachedDoc: () -> StudentInfoDoc?,
    fetchDoc: suspend (interactive: Boolean) -> StudentInfoDoc?,
    savePublicDoc: (StudentInfoDoc) -> Unit,
    onBack: () -> Unit,
    io: CoroutineDispatcher = Dispatchers.Default,
    classifyError: (Exception) -> StudentInfoError = { StudentInfoError.UNAVAILABLE },
    rememberAuthLauncher: (@Composable ((StudentInfoVerifyResult) -> Unit) -> (String, String) -> Unit)? = null,
    onAcquirePrivacy: (() -> () -> Unit)? = null,
    retryProfile: (suspend () -> HelloProfile?)? = null,
    onReportSnapshot: (@Composable (HelloProfile?, List<StudentInfoField>) -> Unit)? = null,
) {
    val strings = AccountStrings.current
    var profile by remember(accountId) { mutableStateOf(initialProfile) }
    var profileChecked by remember(accountId) { mutableStateOf(false) }
    LaunchedEffect(accountId) {
        val loaded = loadProfile()
        ensureActive()
        if (loaded != null) profile = loaded
        profileChecked = true
    }
    val p = profile?.takeIf { it.hasContent() }
    val ss = rememberStudentInfo(
        accountId = accountId,
        cachedDoc = cachedDoc,
        fetchDoc = fetchDoc,
        savePublicDoc = savePublicDoc,
        io = io,
        classifyError = classifyError,
    )
    val requestAuth = key(accountId) {
        rememberAuthLauncher?.invoke { result ->
            ss.keyguardMissing = result == StudentInfoVerifyResult.MISSING
            if (result == StudentInfoVerifyResult.VERIFIED) ss.reveal()
        }
    }
    // hello 已经展示的值：学工档案里值相同的那条不再重复
    val shown = remember(p) { p?.shownValues().orEmpty() }
    val sections = remember(ss.doc, shown, p?.cardId, strings) {
        ss.doc?.let { StudentInfoSections.of(it, shown, p?.cardId, strings.profileCampusCardNo) }
    }

    onReportSnapshot?.invoke(p, sections?.public.orEmpty())

    val glass = rememberPageGlass()
    val scroll = rememberGlassTopAppBarScrollBehavior()
    AppPageScaffold(
        topBar = {
            GlassTopAppBar(
                strings.profileStudentInfoTitle,
                glass = glass,
                scrollBehavior = scroll,
                onBack = onBack,
            )
        },
        recedeBody = false,
    ) { padding ->
        Box(
            Modifier
                .fillMaxSize()
                .nestedScroll(scroll.nestedScrollConnection)
                .overScrollVertical()
                .glassSource(glass),
        ) {
            RecedingBody {
                Column(
                    Modifier
                        .fillMaxSize()
                        .verticalScroll(rememberReportedScrollState(scroll))
                        .padding(horizontal = 16.dp)
                        .padding(
                            top = padding.glassTop(glass) + 12.dp,
                            bottom = padding.calculateBottomPadding() + 24.dp,
                        ),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    if (p != null) {
                        IdentityCard(p, Modifier.enterOnce())
                        if (p.hasMentor()) MentorCard(p, Modifier.enterOnce())
                    } else if (profileChecked && retryProfile != null) {
                        key(accountId) { ProfileRetryCard(retryProfile) { profile = it } }
                    }
                    if (sections != null) {
                        if (sections.public.isNotEmpty()) {
                            InfoCard(strings.profileEnrollmentSection, Modifier.enterOnce()) {
                                FieldGrid(sections.public, copyable = true)
                            }
                        }
                        if (sections.personal.isNotEmpty()) {
                            InfoCard(strings.profileContactSection, Modifier.enterOnce()) {
                                sections.personal.forEach { MaskedLine(it) }
                            }
                        }
                    }
                    // 只有公开缓存时，完整档案的加载提示和重试入口仍然可见。
                    when {
                        sections?.hasSensitive == true -> SensitiveCard(
                            sections = sections,
                            ss = ss,
                            onRequestAuth = requestAuth,
                            onAcquirePrivacy = onAcquirePrivacy,
                            modifier = Modifier.enterOnce(),
                        )
                        ss.loading -> InfoCard(null) { LoadingState(strings.profileLoadingStudentInfo, compact = true) }
                        ss.error != null -> InfoCard(null) {
                            ErrorState(ss.error.orEmpty(), onRetry = { ss.load(interactive = true) }, compact = true)
                        }
                    }
                }
            }
        }
    }
}

/** 仅此按钮可触发个人信息系统的交互认证，学工重试和锁屏验证不联动。 */
@Composable
private fun ProfileRetryCard(retry: suspend () -> HelloProfile?, onLoaded: (HelloProfile) -> Unit) {
    val scope = rememberCoroutineScope()
    var retrying by remember { mutableStateOf(false) }
    fun request() {
        if (retrying) return
        retrying = true
        scope.launch {
            try {
                val loaded = retry()
                ensureActive()
                if (loaded != null) onLoaded(loaded)
            } finally {
                retrying = false
            }
        }
    }
    InfoCard(null) {
        ErrorState(
            title = AccountStrings.current.profileStudentInfoTitle,
            message = AccountStrings.current.profileFetchFailed,
            onRetry = ::request,
            retrying = retrying,
            compact = true,
        )
    }
}

/** hello 上已经展示的原始值，用来给学工档案去重。 */
private fun HelloProfile.shownValues(): Set<String> = listOf(
    name, sno, departmentName, professionName, className, academyName, campusName, cardId,
    grade.takeIf { it > 0 }?.toString().orEmpty(), schoolingLen.takeIf { it > 0 }?.toString().orEmpty(),
).filter(String::isNotBlank).toSet()

private fun HelloProfile.gradeLine(): String = buildList {
    val strings = AccountStrings.current
    if (grade > 0) add(strings.profileGradeFmt(grade))
    if (schoolingLen > 0) add(strings.profileSchoolingLen(schoolingLen))
}.joinToString(" · ")

// ── 卡片 ────────────────────────────────────────────────────────────────

/** 身份卡：主题色渐变铺底，大字姓名、学号，学院专业一行，其余做成小胶囊。 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun IdentityCard(p: HelloProfile, modifier: Modifier) {
    val cs = DzhzTheme.colors
    SolidCard(modifier.fillMaxWidth(), padding = PaddingValues(18.dp)) {
        Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Avatar(p.name.ifBlank { "?" }, size = 52.dp)
                Spacer(Modifier.width(14.dp))
                Column(Modifier.weight(1f)) {
                    if (p.name.isNotBlank()) {
                        Text(p.name, style = DzhzTheme.type.large, fontWeight = FontWeight.Bold, color = cs.ink)
                    }
                    if (p.sno.isNotBlank()) {
                        Text(p.sno, style = DzhzTheme.type.small, color = cs.muted)
                    }
                }
            }
            val major = listOf(p.departmentName, p.professionName).filter(String::isNotBlank).joinToString(" · ")
            if (major.isNotBlank()) {
                Text(major, style = DzhzTheme.type.body, fontWeight = FontWeight.Medium, color = cs.ink)
            }
            val chips = listOf(p.gradeLine(), p.className, p.academyName, p.campusName).filter(String::isNotBlank)
            if (chips.isNotEmpty()) {
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    chips.forEach { chip -> Tag(chip) }
                }
            }
        }
    }
}

@Composable
private fun MentorCard(p: HelloProfile, modifier: Modifier) {
    val strings = AccountStrings.current
    InfoCard(strings.profileMyMentors, modifier) {
        if (p.counselorName.isNotBlank()) {
            MentorRow(strings.profileCounselor, p.counselorName, p.counselorOffice, p.counselorPhone)
        }
        if (p.classTeacherName.isNotBlank()) {
            MentorRow(strings.profileClassTeacher, p.classTeacherName, "", p.classTeacherPhone)
        }
    }
}

/** 圆角卡片：可选的小标题，内容按 12dp 间距排；内容高度变化时平滑过渡。 */
@Composable
private fun InfoCard(
    title: String?,
    modifier: Modifier = Modifier,
    trailing: (@Composable () -> Unit)? = null,
    content: @Composable ColumnScope.() -> Unit,
) {
    SolidCard(
        modifier.fillMaxWidth().animateContentSize(),
        padding = PaddingValues(horizontal = 16.dp, vertical = 14.dp),
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
            if (title != null) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        title,
                        style = DzhzTheme.type.note,
                        fontWeight = FontWeight.Medium,
                        color = DzhzTheme.colors.muted,
                        modifier = Modifier.weight(1f),
                    )
                    trailing?.invoke()
                }
            }
            content()
        }
    }
}

/**
 * 字段排成格子：栏目名小字在上、值在下。短值两两并排，长值独占一行（纯排版，不按名字判断）。
 * [copyable] = false 时不响应长按复制：敏感值明文只活在受保护的展示里，不进剪贴板。
 */
@Composable
private fun FieldGrid(fields: List<StudentInfoField>, copyable: Boolean) {
    val rows = remember(fields) {
        buildList<List<StudentInfoField>> {
            var pending: StudentInfoField? = null
            fields.forEach { f ->
                val short = f.value.length <= SHORT_VALUE && f.caption.length <= SHORT_CAPTION
                when {
                    !short -> {
                        pending?.let { add(listOf(it)) }
                        pending = null
                        add(listOf(f))
                    }
                    pending == null -> pending = f
                    else -> {
                        add(listOf(pending, f))
                        pending = null
                    }
                }
            }
            pending?.let { add(listOf(it)) }
        }
    }
    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        rows.forEach { row ->
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                row.forEach { FieldCell(it, copyable, Modifier.weight(1f)) }
                if (row.size == 1 && row[0].value.length <= SHORT_VALUE) Spacer(Modifier.weight(1f))
            }
        }
    }
}

private const val SHORT_VALUE = 10
private const val SHORT_CAPTION = 6

@Composable
private fun FieldCell(field: StudentInfoField, copyable: Boolean, modifier: Modifier) = FieldRow(
    field.caption,
    field.value,
    modifier,
    stacked = true,
    copy = if (copyable) rememberCopyText() else null,
    // 敏感信息里的证件号、电话
    veil = if (!copyable && field.value.count(Char::isDigit) >= 7) PrivateThings.Identity else null,
)

/** 个人级一行：默认打码，点一下看全（淡入淡出切换），再点收起。 */
@Composable
private fun MaskedLine(field: StudentInfoField) = FieldRow(
    field.caption,
    field.value,
    Modifier.fillMaxWidth(),
    stacked = true,
    // 设置里开了「隐藏手机号和证件号」时整个值用颗粒遮住，不露头尾几位
    veil = PrivateThings.Identity,
    masked = StudentInfoPrivacy.maskValue(field.value),
)

/**
 * 老师一行：身份小字、姓名，下面办公室和号码；有能拨的号码时右边一颗拨号钮（多个号码先选）。
 * 号码长按复制原文（保留分机号）。
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun MentorRow(role: String, name: String, office: String, phone: String) {
    val strings = AccountStrings.current
    val cs = DzhzTheme.colors
    val dial = rememberPhoneDialer()
    val copy = rememberCopyText()
    val numbers = remember(phone) { phone.toDialableTels() }
    val shownPhone = remember(phone) { phone.withXianAreaCode() }
    var choosing by remember { mutableStateOf(false) }
    Row(verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text(role, style = DzhzTheme.type.note, color = cs.muted)
            Text(
                name,
                style = DzhzTheme.type.body,
                fontWeight = FontWeight.SemiBold,
                color = cs.ink,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.copyOnLongPress(name, copy),
            )
            val sub = listOf(office, shownPhone).filter(String::isNotBlank).joinToString(" · ")
            if (sub.isNotBlank()) {
                Text(
                    sub,
                    style = DzhzTheme.type.note,
                    color = cs.muted,
                    modifier = Modifier.copyOnLongPress(shownPhone.ifBlank { office }, copy),
                )
            }
        }
        if (numbers.isNotEmpty()) {
            Box {
                PillButton(
                    strings.profileDial,
                    { if (numbers.size == 1) dial(numbers[0]) else choosing = true },
                    small = true,
                    tonal = true,
                    icon = Icons.Default.Call,
                    onLongClick = { copy(shownPhone) },
                )
                AppDropdownMenu(expanded = choosing, onDismissRequest = { choosing = false }) {
                    numbers.forEach { number ->
                        option(strings.profileDialNumber(number)) { dial(number) }
                    }
                }
            }
        }
    }
}

/**
 * 敏感信息卡。锁着时显示摘要与「验证后查看」；系统锁屏验证通过后现取一次再展开，
 * 显示期间启用窗口防截图，右上角倒计时、到点自动收起。家庭成员、教育经历每条一块小底色。
 */
@Composable
private fun SensitiveCard(
    sections: StudentInfoSections,
    ss: StudentInfoState,
    onRequestAuth: ((String, String) -> Unit)?,
    onAcquirePrivacy: (() -> () -> Unit)?,
    modifier: Modifier,
) {
    val strings = AccountStrings.current
    val cs = DzhzTheme.colors
    val revealed = ss.revealToken > 0
    var left by remember(ss.revealToken) { mutableIntStateOf(REVEAL_SECONDS) }
    LaunchedEffect(ss.revealToken) {
        if (ss.revealToken <= 0) return@LaunchedEffect
        while (left > 0) {
            delay(1_000)
            left--
        }
        ss.hide()
    }
    val progress by animateFloatAsState(
        if (revealed) left / REVEAL_SECONDS.toFloat() else 1f,
        tween(900),
        label = "revealLeft",
    )

    // 敏感字段展示期间禁止截图 / 概览
    DisposableEffect(revealed, onAcquirePrivacy) {
        val release = if (revealed) onAcquirePrivacy?.invoke() else null
        onDispose { release?.invoke() }
    }
    var authUnavailable by remember { mutableStateOf(false) }

    InfoCard(
        title = strings.profileSensitiveTitle,
        modifier = modifier,
        trailing = {
            if (revealed) {
                Text(strings.profileHideAfterSeconds(left), style = DzhzTheme.type.note, color = cs.muted)
            } else {
                Icon(Icons.Default.Lock, contentDescription = null, tint = cs.muted, modifier = Modifier.size(16.dp))
            }
        },
    ) {
        if (revealed) {
            ProgressLine(progress, Modifier.fillMaxWidth(), height = 3.dp)
            if (sections.sensitive.isNotEmpty()) FieldGrid(sections.sensitive, copyable = false)
            sections.restricted.forEach { part ->
                Text(part.title, style = DzhzTheme.type.small, fontWeight = FontWeight.SemiBold, color = cs.ink)
                part.rows.forEach { row ->
                    SolidCard(
                        Modifier.fillMaxWidth(),
                        color = AppInsetColor,
                        corner = Corners.Block,
                        padding = PaddingValues(12.dp),
                    ) {
                        FieldGrid(row, copyable = false)
                    }
                }
            }
            if (onAcquirePrivacy != null) {
                Text(strings.profileScreenshotBlocked, style = DzhzTheme.type.note, color = cs.muted)
            }
        } else {
            Text(
                strings.profileSensitiveSummaryPrefix +
                    sections.restricted.joinToString("") { " · ${it.title}" } +
                    strings.profileSensitiveSummarySuffix(REVEAL_SECONDS),
                style = DzhzTheme.type.note,
                color = cs.muted,
            )
            ss.error?.let { NoticeBar(it, tone = NoticeTone.Danger) }
            if (ss.keyguardMissing) {
                NoticeBar(strings.profileNoScreenLock, tone = NoticeTone.Danger)
            }
            if (authUnavailable) {
                NoticeBar(strings.profileAuthUnavailable, tone = NoticeTone.Danger)
            }
            PillButton(
                text = strings.profileVerifyToView,
                onClick = {
                    if (onRequestAuth == null) {
                        authUnavailable = true
                        return@PillButton
                    }
                    ss.keyguardMissing = false
                    authUnavailable = false
                    onRequestAuth(
                        strings.profileAuthPromptTitle,
                        strings.profileAuthPromptDesc(REVEAL_SECONDS),
                    )
                },
                modifier = Modifier.fillMaxWidth(),
                primary = true,
            )
        }
    }
}

private const val REVEAL_SECONDS = 60

// ── 数据 ────────────────────────────────────────────────────────────────

/**
 * 学工档案在页面上的状态：先读公开级缓存，再现取整份；验证通过后再现取一次才展开敏感项。
 * 状态绑账号：切换账号时整个重建，旧账号的资料与验证状态不会带过来。
 */
@Stable
internal class StudentInfoState(
    private val scope: CoroutineScope,
    private val fetch: suspend (interactive: Boolean) -> StudentInfoDoc?,
    private val save: (StudentInfoDoc) -> Unit,
    private val io: CoroutineDispatcher,
    private val classifyError: (Exception) -> StudentInfoError,
    cached: StudentInfoDoc?,
) {
    var doc by mutableStateOf(cached)
    var loading by mutableStateOf(false)
    var error by mutableStateOf<String?>(null)
    /** 敏感项展开的代次；0 = 锁着。 */
    var revealToken by mutableIntStateOf(0)

    var keyguardMissing by mutableStateOf(false)
    private var pending: Job? = null
    private var generation = 0L

    fun load(interactive: Boolean = false) = request(interactive, reveal = false)

    /** 通过系统验证后现取一次，只有最新请求可以展开。 */
    fun reveal() = request(interactive = true, reveal = true)

    private fun request(interactive: Boolean, reveal: Boolean) {
        val requestId = ++generation
        pending?.cancel()
        loading = true
        error = null
        pending = scope.launch {
            try {
                val fresh = fetch(interactive)
                ensureActive()
                if (fresh == null) {
                    error = AccountStrings.current.profileStudentInfoUnavailable
                } else {
                    doc = fresh
                    if (reveal) revealToken++ else withContext(io) { save(fresh) }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                ensureActive()
                error = studentInfoErrorText(classifyError(e))
            } finally {
                if (generation == requestId) loading = false
            }
        }
    }

    fun hide() {
        revealToken = 0
    }
}

private fun studentInfoErrorText(kind: StudentInfoError): String = when (kind) {
    StudentInfoError.VERIFICATION_REQUIRED -> AccountStrings.current.profileStudentInfoVerificationRequired
    StudentInfoError.AUTH_EXPIRED -> AccountStrings.current.profileStudentInfoUnavailableAuth
    StudentInfoError.UNAVAILABLE -> AccountStrings.current.profileStudentInfoUnavailable
}

@Composable
private fun rememberStudentInfo(
    accountId: String,
    cachedDoc: () -> StudentInfoDoc?,
    fetchDoc: suspend (interactive: Boolean) -> StudentInfoDoc?,
    savePublicDoc: (StudentInfoDoc) -> Unit,
    io: CoroutineDispatcher,
    classifyError: (Exception) -> StudentInfoError,
): StudentInfoState {
    return key(accountId, io) {
        val scope = rememberCoroutineScope()
        val fetch by rememberUpdatedState(fetchDoc)
        val save by rememberUpdatedState(savePublicDoc)
        val classify by rememberUpdatedState(classifyError)
        val state = remember {
            StudentInfoState(
                scope = scope,
                fetch = { fetch(it) },
                save = { save(it) },
                io = io,
                classifyError = { classify(it) },
                cached = cachedDoc(),
            )
        }
        DisposableEffect(state) {
            state.load()
            onDispose { state.hide() }
        }
        state
    }
}

/** 页面上的分组：公开（含 hello 补的校园卡号）、个人、基本信息里的敏感项、整栏从严的栏目。 */
private class StudentInfoSections(
    val public: List<StudentInfoField>,
    val personal: List<StudentInfoField>,
    val sensitive: List<StudentInfoField>,
    val restricted: List<StudentInfoPart>,
) {
    val hasSensitive: Boolean get() = sensitive.isNotEmpty() || restricted.isNotEmpty()

    companion object {
        /** 基本信息按值去重：hello 已展示的、或前面出现过的同值字段只留第一条。 */
        fun of(
            doc: StudentInfoDoc,
            shown: Set<String>,
            cardId: String?,
            cardCaption: String,
        ): StudentInfoSections {
            val seen = shown.toMutableSet()
            val base = doc.parts.filterNot { it.restricted }.flatMap { it.rows.flatten() }
                .filter { seen.add(it.value) }
            val card = cardId?.takeIf { it.isNotBlank() }
                ?.let { listOf(StudentInfoField(cardCaption, "cardId", it, StudentFieldLevel.PUBLIC)) }.orEmpty()
            return StudentInfoSections(
                public = base.filter { it.level == StudentFieldLevel.PUBLIC } + card,
                personal = base.filter { it.level == StudentFieldLevel.PERSONAL },
                sensitive = base.filter { it.level == StudentFieldLevel.SENSITIVE },
                restricted = doc.parts.filter { it.restricted && it.rows.isNotEmpty() },
            )
        }
    }
}
