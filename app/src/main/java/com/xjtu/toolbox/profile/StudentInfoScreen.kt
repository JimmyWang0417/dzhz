package com.xjtu.toolbox.profile

import io.github.dzhz.ui.nav.RecedingBody
import io.github.dzhz.ui.feedback.NoticeTone
import io.github.dzhz.ui.feedback.NoticeBar
import io.github.dzhz.ui.theme.DzhzTheme
import io.github.dzhz.ui.controls.Icon
import io.github.dzhz.ui.controls.Text
import io.github.dzhz.ui.lists.FieldRow
import io.github.dzhz.ui.feedback.ProgressLine
import io.github.dzhz.ui.controls.Avatar
import io.github.dzhz.ui.theme.Corners
import io.github.dzhz.ui.surface.AppInsetColor
import io.github.dzhz.ui.surface.SolidCard
import androidx.compose.foundation.layout.PaddingValues
import io.github.dzhz.ui.controls.Tag
import com.xjtu.toolbox.ui.PrivateThings
import io.github.dzhz.ui.controls.PillButton
import io.github.dzhz.ui.feedback.LoadingState
import io.github.dzhz.ui.feedback.ErrorState
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Call
import androidx.compose.material.icons.filled.Lock
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.xjtu.toolbox.auth.AppLoginState
import com.xjtu.toolbox.auth.AuthExpiredException
import com.xjtu.toolbox.auth.MfaCancelledException
import com.xjtu.toolbox.auth.MfaRequiredException
import com.xjtu.toolbox.auth.SafetyVerifyRequiredException
import com.xjtu.toolbox.demo.DemoStudent
import com.xjtu.toolbox.hello.HelloProfile
import com.xjtu.toolbox.hello.HelloProfileStore
import io.github.dzhz.ui.input.copyOnLongPress
import com.xjtu.toolbox.platform.rememberCopyText
import com.xjtu.toolbox.platform.rememberPhoneDialer
import io.github.dzhz.ui.overlay.AppDropdownMenu
import io.github.dzhz.ui.page.AppPageScaffold
import io.github.dzhz.ui.motion.enterOnce
import io.github.dzhz.ui.glass.GlassTopAppBar
import io.github.dzhz.ui.glass.glassSource
import io.github.dzhz.ui.glass.glassTop
import io.github.dzhz.ui.glass.rememberGlassTopAppBarScrollBehavior
import io.github.dzhz.ui.glass.rememberPageGlass
import io.github.dzhz.ui.glass.rememberReportedScrollState
import com.xjtu.toolbox.util.toDialableTels
import com.xjtu.toolbox.util.withXianAreaCode
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import io.github.dzhz.ui.feedback.overScrollVertical
import com.xjtu.toolbox.app.l10n.AppStrings

/**
 * 个人档案页（#857）。两个来源合成一份：hello.xjtu.edu.cn 给身份与老师，学工系统「基本信息」给其余字段（#721）。
 * 同一个值两边都有时以 hello 为准，学工那条不再重复列出。
 *
 * 学工字段分三级：公开直接显示；个人打码、点开看全；敏感要系统验证、60 秒自动隐藏、显示期间禁止截图。
 * 落盘的只有公开级（打开先显示、没网也能看），个人与敏感级每次现取、只活在内存里。
 */
@Composable
fun StudentInfoScreen(
    loginState: AppLoginState,
    accountManager: com.xjtu.toolbox.account.AccountManager,
    demo: DemoStudent?,
    onBack: () -> Unit,
) {
    val ctx = LocalContext.current
    val accountId = if (demo == null) loginState.accountId else com.xjtu.toolbox.account.DEMO_ACCOUNT_ID
    var profile by remember(accountId) {
        mutableStateOf(if (demo != null) HelloProfile(
            name = demo.name, sno = demo.studentId, departmentName = demo.department,
            professionName = demo.major, className = demo.className, academyName = demo.academy,
            campusName = demo.campus, grade = demo.grade, schoolingLen = demo.schoolingYears, cardId = demo.cardNumber,
        ) else accountId.takeIf { it.isNotBlank() }?.let { HelloProfileStore.cached(ctx, it) })
    }
    LaunchedEffect(accountId) {
        if (demo == null && accountId.isNotBlank()) HelloProfileStore.ensure(ctx, accountManager)?.let { profile = it }
    }
    val p = profile?.takeIf { it.hasContent() }
    val ss = rememberStudentInfo(accountId, persist = demo == null) { interactive ->
        if (demo == null) StudentInfoSource.load(loginState, interactive) else StudentInfoSource.demo(demo)
    }
    // hello 已经展示的值：学工档案里值相同的那条不再重复
    val shown = remember(p) { p?.shownValues().orEmpty() }
    val sections = remember(ss.doc, shown, p?.cardId) { ss.doc?.let { StudentInfoSections.of(it, shown, p?.cardId) } }

    // 给小岱：身份、老师和公开字段；个人与敏感级不进页面快照（要读走 student_info 工具，个人级逐次确认、敏感级不给）
    com.xjtu.toolbox.ui.components.ReportToPidai(title = AppStrings.current.profileStudentInfoTitle, screenshotAllowed = { false }) {
        com.xjtu.toolbox.ui.components.pidaiSnapshot {
            p?.let {
                note("身份：" + listOf(it.departmentName, it.professionName, it.gradeLine(), it.className, it.academyName, it.campusName) // l10n-ignore
                    .filter(String::isNotBlank).joinToString("｜"))
                it.mentorLines().forEach(::note)
            }
            sections?.public?.forEach { f -> filter(f.caption, f.value) }
            note("个人与敏感信息不在页面快照里") // l10n-ignore
        }
    }

    val glass = rememberPageGlass()
    val scroll = rememberGlassTopAppBarScrollBehavior()
    AppPageScaffold(topBar = { GlassTopAppBar(AppStrings.current.profileStudentInfoTitle, glass = glass, scrollBehavior = scroll, onBack = onBack) }, recedeBody = false) { padding ->
        Box(Modifier.fillMaxSize().nestedScroll(scroll.nestedScrollConnection).overScrollVertical().glassSource(glass)) { RecedingBody { Column(
            Modifier
                .fillMaxSize()
                .verticalScroll(rememberReportedScrollState(scroll))
                .padding(horizontal = 16.dp)
                .padding(top = padding.glassTop(glass) + 12.dp, bottom = padding.calculateBottomPadding() + 24.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            if (p != null) {
                IdentityCard(p, Modifier.enterOnce())
                if (p.hasMentor()) MentorCard(p, Modifier.enterOnce())
            }
            if (sections != null) {
                if (sections.public.isNotEmpty()) {
                    InfoCard(AppStrings.current.profileEnrollmentSection, Modifier.enterOnce()) { FieldGrid(sections.public, copyable = true) }
                }
                if (sections.personal.isNotEmpty()) {
                    InfoCard(AppStrings.current.profileContactSection, Modifier.enterOnce()) { sections.personal.forEach { MaskedLine(it) } }
                }
            }
            // 没有敏感信息说明整份还没取到（可能只有存下的公开资料），在这里说明进度或失败原因；取到以后由那张卡自己提示
            if (sections?.hasSensitive == true) SensitiveCard(sections, ss, Modifier.enterOnce())
            else if (ss.loading) InfoCard(null) { LoadingState(AppStrings.current.profileLoadingStudentInfo, compact = true) }
            else ss.error?.let { InfoCard(null) { ErrorState(it, onRetry = { ss.load(interactive = true) }, compact = true) } }
        } } }
    }
}

/** hello 上已经展示的原始值，用来给学工档案去重。 */
private fun HelloProfile.shownValues(): Set<String> = listOf(
    name, sno, departmentName, professionName, className, academyName, campusName, cardId,
    grade.takeIf { it > 0 }?.toString().orEmpty(), schoolingLen.takeIf { it > 0 }?.toString().orEmpty(),
).filter(String::isNotBlank).toSet()

private fun HelloProfile.gradeLine(): String = buildList {
    if (grade > 0) add(AppStrings.current.profileGradeFmt(grade))
    if (schoolingLen > 0) add(AppStrings.current.profileSchoolingLen(schoolingLen))
}.joinToString(" · ")

private fun HelloProfile.mentorLines(): List<String> = buildList {
    if (counselorName.isNotBlank()) add("辅导员：" + listOf(counselorName, counselorPhone, counselorOffice).filter(String::isNotBlank).joinToString("，")) // l10n-ignore
    if (classTeacherName.isNotBlank()) add("班主任：" + listOf(classTeacherName, classTeacherPhone).filter(String::isNotBlank).joinToString("，")) // l10n-ignore
}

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
                if (p.name.isNotBlank()) Text(p.name, style = DzhzTheme.type.large, fontWeight = FontWeight.Bold, color = cs.ink)
                if (p.sno.isNotBlank()) Text(p.sno, style = DzhzTheme.type.small, color = cs.muted)
            }
        }
        val major = listOf(p.departmentName, p.professionName).filter(String::isNotBlank).joinToString(" · ")
        if (major.isNotBlank()) Text(major, style = DzhzTheme.type.body, fontWeight = FontWeight.Medium, color = cs.ink)
        val chips = listOf(p.gradeLine(), p.className, p.academyName, p.campusName).filter(String::isNotBlank)
        if (chips.isNotEmpty()) {
            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                chips.forEach { chip ->
                    Tag(chip)
                }
            }
        }
    }
}
}

@Composable
private fun MentorCard(p: HelloProfile, modifier: Modifier) = InfoCard(AppStrings.current.profileMyMentors, modifier) {
    if (p.counselorName.isNotBlank()) MentorRow(AppStrings.current.profileCounselor, p.counselorName, p.counselorOffice, p.counselorPhone)
    if (p.classTeacherName.isNotBlank()) MentorRow(AppStrings.current.profileClassTeacher, p.classTeacherName, "", p.classTeacherPhone)
}

/** 圆角卡片：可选的小标题，内容按 12dp 间距排；内容高度变化时平滑过渡。 */
@Composable
private fun InfoCard(
    title: String?,
    modifier: Modifier = Modifier,
    trailing: (@Composable () -> Unit)? = null,
    content: @Composable ColumnScope.() -> Unit,
) {
    SolidCard(modifier.fillMaxWidth().animateContentSize(), padding = PaddingValues(horizontal = 16.dp, vertical = 14.dp)) {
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

@Composable
private fun StatusText(text: String) =
    Text(text, style = DzhzTheme.type.small, color = DzhzTheme.colors.muted)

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
                    !short -> { pending?.let { add(listOf(it)) }; pending = null; add(listOf(f)) }
                    pending == null -> pending = f
                    else -> { add(listOf(pending!!, f)); pending = null }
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
    field.caption, field.value, modifier, stacked = true,
    copy = if (copyable) rememberCopyText() else null,
    // 敏感信息里的证件号、电话
    veil = if (!copyable && field.value.count(Char::isDigit) >= 7) PrivateThings.Identity else null,
)

/** 个人级一行：默认打码，点一下看全（淡入淡出切换），再点收起。 */
@Composable
private fun MaskedLine(field: StudentInfoField) = FieldRow(
    field.caption, field.value, Modifier.fillMaxWidth(), stacked = true,
    // 设置里开了「隐藏手机号和证件号」时整个值用颗粒遮住，不露头尾几位
    veil = PrivateThings.Identity, masked = StudentInfoPrivacy.maskValue(field.value),
)

/**
 * 老师一行：身份小字、姓名，下面办公室和号码；有能拨的号码时右边一颗拨号钮（多个号码先选）。
 * 号码长按复制原文（保留分机号）。
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun MentorRow(role: String, name: String, office: String, phone: String) {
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
                PillButton(AppStrings.current.profileDial, { if (numbers.size == 1) dial(numbers[0]) else choosing = true }, small = true, tonal = true, icon = Icons.Default.Call, onLongClick = { copy(shownPhone) })
                AppDropdownMenu(expanded = choosing, onDismissRequest = { choosing = false }) {
                    numbers.forEach { number ->
                        option(AppStrings.current.profileDialNumber(number)) { dial(number) }
                    }
                }
            }
        }
    }
}

/**
 * 敏感信息卡。锁着时是几条模糊的占位条和「验证后查看」；系统锁屏验证通过后现取一次再展开，
 * 显示期间窗口加 FLAG_SECURE，右上角倒计时、到点自动收起。家庭成员、教育经历每条一块小底色。
 */
@Composable
private fun SensitiveCard(sections: StudentInfoSections, ss: StudentInfoState, modifier: Modifier) {
    val context = LocalContext.current
    val cs = DzhzTheme.colors
    val revealed = ss.revealedAt != null
    var left by remember(ss.revealedAt) { mutableIntStateOf(REVEAL_SECONDS) }
    LaunchedEffect(ss.revealedAt) {
        if (ss.revealedAt == null) return@LaunchedEffect
        while (left > 0) {
            delay(1_000)
            left--
        }
        ss.hide()
    }
    val progress by animateFloatAsState(if (revealed) left / REVEAL_SECONDS.toFloat() else 1f, tween(900), label = "revealLeft")

    // 敏感字段展示期间禁止截图 / 概览
    DisposableEffect(revealed) {
        var c: android.content.Context? = context
        while (c != null && c !is android.app.Activity && c is android.content.ContextWrapper) c = c.baseContext
        val window = (c as? android.app.Activity)?.window
        if (revealed) window?.addFlags(android.view.WindowManager.LayoutParams.FLAG_SECURE)
        else window?.clearFlags(android.view.WindowManager.LayoutParams.FLAG_SECURE)
        onDispose { window?.clearFlags(android.view.WindowManager.LayoutParams.FLAG_SECURE) }
    }
    val authLauncher = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
        if (result.resultCode == android.app.Activity.RESULT_OK) ss.reveal()
    }
    var keyguardMissing by remember { mutableStateOf(false) }

    InfoCard(
        title = AppStrings.current.profileSensitiveTitle,
        modifier = modifier,
        trailing = {
            if (revealed) Text(AppStrings.current.profileHideAfterSeconds(left), style = DzhzTheme.type.note, color = cs.muted)
            else Icon(Icons.Default.Lock, contentDescription = null, tint = cs.muted, modifier = Modifier.size(16.dp))
        },
    ) {
        if (revealed) {
            ProgressLine(progress, Modifier.fillMaxWidth(), height = 3.dp)
            if (sections.sensitive.isNotEmpty()) FieldGrid(sections.sensitive, copyable = false)
            sections.restricted.forEach { part ->
                Text(part.title, style = DzhzTheme.type.small, fontWeight = FontWeight.SemiBold, color = cs.ink)
                part.rows.forEach { row ->
                    SolidCard(Modifier.fillMaxWidth(), color = AppInsetColor, corner = Corners.Block, padding = PaddingValues(12.dp)) { FieldGrid(row, copyable = false) }
                }
            }
            Text(AppStrings.current.profileScreenshotBlocked, style = DzhzTheme.type.note, color = cs.muted)
        } else {
            Text(
                AppStrings.current.profileSensitiveSummaryPrefix + sections.restricted.joinToString("") { "、${it.title}" } + AppStrings.current.profileSensitiveSummarySuffix(REVEAL_SECONDS),
                style = DzhzTheme.type.note,
                color = cs.muted,
            )
            ss.error?.let { NoticeBar(it, tone = NoticeTone.Danger) }
            if (keyguardMissing) {
                NoticeBar(AppStrings.current.profileNoScreenLock, tone = NoticeTone.Danger)
            }
            PillButton(
                text = AppStrings.current.profileVerifyToView,
                onClick = {
                    val km = context.getSystemService(android.content.Context.KEYGUARD_SERVICE) as? android.app.KeyguardManager
                    if (km == null || !km.isKeyguardSecure) {
                        keyguardMissing = true
                    } else {
                        authLauncher.launch(km.createConfirmDeviceCredentialIntent(AppStrings.current.profileAuthPromptTitle, AppStrings.current.profileAuthPromptDesc(REVEAL_SECONDS)))
                    }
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
private class StudentInfoState(
    private val scope: kotlinx.coroutines.CoroutineScope,
    /** 参数为 true 时允许弹出短信验证。 */
    private val fetch: suspend (interactive: Boolean) -> StudentInfoDoc?,
    /** 现取成功后存公开级；演示账号不存。 */
    private val save: (StudentInfoDoc) -> Unit,
    cached: StudentInfoDoc?,
) {
    var doc by mutableStateOf(cached)
    var loading by mutableStateOf(false)
    var error by mutableStateOf<String?>(null)
    /** 敏感项展开的时刻；null = 锁着。 */
    var revealedAt by mutableStateOf<Long?>(null)

    /** 打开页面时静默取；[interactive] 用于用户点的重试，需要短信验证时弹出来。 */
    fun load(interactive: Boolean = false) {
        loading = true
        error = null
        scope.launch {
            try {
                val fresh = fetch(interactive)
                if (fresh != null) {
                    doc = fresh
                    kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) { save(fresh) }
                } else {
                    error = AppStrings.current.profileStudentInfoUnavailable
                }
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Exception) {
                error = studentInfoError(e)
            } finally {
                loading = false
            }
        }
    }

    /** 验证通过：现取一次再展开（每次查看都现取），倒计时从头开始。 */
    fun reveal() {
        scope.launch {
            error = null
            try {
                val fresh = fetch(true)
                if (fresh != null) {
                    doc = fresh
                    revealedAt = android.os.SystemClock.elapsedRealtime()
                } else {
                    error = AppStrings.current.profileStudentInfoUnavailable
                }
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Exception) {
                error = studentInfoError(e)
            }
        }
    }

    fun hide() {
        revealedAt = null
    }
}

private fun studentInfoError(error: Exception): String = when (error) {
    is MfaRequiredException, is MfaCancelledException, is SafetyVerifyRequiredException -> AppStrings.current.profileStudentInfoVerificationRequired
    is AuthExpiredException -> AppStrings.current.profileStudentInfoUnavailableAuth
    else -> AppStrings.current.profileStudentInfoUnavailable
}

@Composable
private fun rememberStudentInfo(accountId: String, persist: Boolean, fetch: suspend (interactive: Boolean) -> StudentInfoDoc?): StudentInfoState {
    val ctx = LocalContext.current.applicationContext
    val scope = rememberCoroutineScope()
    val state = remember(accountId) {
        StudentInfoState(
            scope,
            fetch,
            save = { if (persist) StudentInfoSource.savePublic(ctx, accountId, it) },
            cached = if (persist) StudentInfoSource.cachedPublic(ctx, accountId) else null,
        )
    }
    LaunchedEffect(accountId) { state.load() }
    return state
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
        fun of(doc: StudentInfoDoc, shown: Set<String>, cardId: String?): StudentInfoSections {
            val seen = shown.toMutableSet()
            val base = doc.parts.filterNot { it.restricted }.flatMap { it.rows.flatten() }
                .filter { seen.add(it.value) }
            val card = cardId?.takeIf { it.isNotBlank() }
                ?.let { listOf(StudentInfoField(AppStrings.current.profileCampusCardNo, "cardId", it, StudentFieldLevel.PUBLIC)) }.orEmpty()
            return StudentInfoSections(
                public = base.filter { it.level == StudentFieldLevel.PUBLIC } + card,
                personal = base.filter { it.level == StudentFieldLevel.PERSONAL },
                sensitive = base.filter { it.level == StudentFieldLevel.SENSITIVE },
                restricted = doc.parts.filter { it.restricted && it.rows.isNotEmpty() },
            )
        }
    }
}
