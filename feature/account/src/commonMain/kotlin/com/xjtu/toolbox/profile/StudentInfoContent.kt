package com.xjtu.toolbox.profile

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Call
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.Visibility
import androidx.compose.material.icons.filled.VisibilityOff
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.xjtu.toolbox.account.PROFILE_RADIUS
import com.xjtu.toolbox.hello.HelloProfile
import com.xjtu.toolbox.platform.copyOnLongPress
import com.xjtu.toolbox.platform.rememberCopyText
import com.xjtu.toolbox.platform.rememberPhoneDialer
import com.xjtu.toolbox.ui.components.AppCardColor
import com.xjtu.toolbox.ui.components.AppDropdownMenu
import com.xjtu.toolbox.ui.components.AppDropdownMenuItem
import com.xjtu.toolbox.ui.components.AppPageScaffold
import com.xjtu.toolbox.ui.components.enterOnce
import com.xjtu.toolbox.ui.glass.GlassTopAppBar
import com.xjtu.toolbox.ui.glass.glassSource
import com.xjtu.toolbox.ui.glass.glassTop
import com.xjtu.toolbox.ui.glass.rememberCouiTopAppBarScrollBehavior
import com.xjtu.toolbox.ui.glass.rememberPageGlass
import com.xjtu.toolbox.ui.glass.rememberReportedScrollState
import com.xjtu.toolbox.util.toDialableTels
import com.xjtu.toolbox.util.withXianAreaCode
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import top.yukonga.miuix.kmp.basic.ButtonDefaults
import top.yukonga.miuix.kmp.basic.Icon
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.basic.TextButton
import top.yukonga.miuix.kmp.squircle.squircleClip
import top.yukonga.miuix.kmp.theme.MiuixTheme
import com.xjtu.toolbox.ui.components.overScrollVertical
import com.xjtu.toolbox.ui.sensitive
import com.xjtu.toolbox.ui.components.LocalPageVisible
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlin.time.TimeSource

enum class DeviceVerificationResult { VERIFIED, MISSING, DENIED }

/**
 * 个人档案页（#857）。两个来源合成一份：hello.xjtu.edu.cn 给身份与老师，学工系统「基本信息」给其余字段（#721）。
 * 同一个值两边都有时以 hello 为准，学工那条不再重复列出。
 *
 * 学工字段分三级：公开直接显示；个人打码、点开看全；敏感要系统验证、60 秒自动隐藏、显示期间禁止截图。
 * 落盘的只有公开级（打开先显示、没网也能看），个人与敏感级每次现取、只活在内存里。
 */
@Composable
fun StudentInfoContent(
    accountId: String,
    cachedProfile: () -> HelloProfile?,
    refreshProfile: suspend () -> HelloProfile?,
    cache: com.xjtu.toolbox.schedule.ScheduleCacheStore?,
    fetch: suspend () -> StudentInfoDoc?,
    verify: suspend (title: String, description: String) -> DeviceVerificationResult,
    isCurrent: () -> Boolean,
    onBack: () -> Unit,
) = key(accountId) {
    val scope = rememberCoroutineScope()
    val owner by rememberUpdatedState(isCurrent)
    var profile by remember { mutableStateOf(cachedProfile()) }
    LaunchedEffect(Unit) {
        if (accountId.isNotBlank()) {
            val fresh = try {
                refreshProfile()
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                null
            }
            if (fresh != null && owner()) profile = fresh
        }
    }
    val ss = remember {
        StudentInfoState(
            scope, fetch,
            save = { doc -> if (owner()) cache?.let { StudentInfoCache.savePublic(it, doc) } },
            cached = cache?.let(StudentInfoCache::cachedPublic),
        ) { owner() }
    }
    LaunchedEffect(ss) { ss.load() }
    DisposableEffect(ss) { onDispose { ss.leavePage() } }
    val p = profile?.takeIf { it.hasContent() }
    // hello 已经展示的值：学工档案里值相同的那条不再重复
    val shown = remember(p) { p?.shownValues().orEmpty() }
    val sections = remember(ss.doc, shown, p?.cardId) { ss.doc?.let { StudentInfoSections.of(it, shown, p?.cardId) } }

    // 给小岱：身份、老师和公开字段；个人与敏感级不进页面快照（要读走 student_info 工具，个人级逐次确认、敏感级不给）
    com.xjtu.toolbox.ui.components.ReportToPidai(title = "个人档案", screenshotAllowed = { false }) {
        com.xjtu.toolbox.ui.components.pidaiSnapshot {
            p?.let {
                note("身份：" + listOf(it.departmentName, it.professionName, it.gradeLine(), it.className, it.academyName, it.campusName)
                    .filter(String::isNotBlank).joinToString("｜"))
                it.mentorLines().forEach(::note)
            }
            sections?.public?.forEach { f -> filter(f.caption, f.value) }
            note("个人与敏感信息不在页面快照里")
        }
    }

    val glass = rememberPageGlass()
    val scroll = rememberCouiTopAppBarScrollBehavior()
    AppPageScaffold(topBar = { GlassTopAppBar("个人档案", glass = glass, scrollBehavior = scroll, onBack = onBack) }) { padding ->
        Column(
            Modifier
                .fillMaxSize()
                .nestedScroll(scroll.nestedScrollConnection)
                .overScrollVertical()
                .glassSource(glass)
                .verticalScroll(rememberReportedScrollState(scroll))
                .padding(horizontal = 16.dp)
                .padding(top = padding.glassTop(glass) + 12.dp, bottom = padding.calculateBottomPadding() + 24.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            if (p != null) {
                IdentityCard(p, Modifier.enterOnce(0))
                if (p.hasMentor()) MentorCard(p, Modifier.enterOnce(1))
            }
            when {
                sections != null -> {
                    if (sections.public.isNotEmpty()) {
                        InfoCard("学籍", Modifier.enterOnce(2)) { FieldGrid(sections.public, copyable = true) }
                    }
                    if (sections.personal.isNotEmpty()) {
                        InfoCard("联系方式", Modifier.enterOnce(3)) { sections.personal.forEach { MaskedLine(it) } }
                    }
                    if (sections.hasSensitive) SensitiveCard(sections, ss, Modifier.enterOnce(4), verify)
                }
                ss.loading -> InfoCard(null) { StatusText("正在读取学工档案…") }
                ss.error != null -> InfoCard(null) {
                    StatusText(ss.error.orEmpty())
                    TextButton(text = "重试", onClick = ss::load, colors = ButtonDefaults.textButtonColorsPrimary())
                }
            }
        }
    }
}

/** hello 上已经展示的原始值，用来给学工档案去重。 */
private fun HelloProfile.shownValues(): Set<String> = listOf(
    name, sno, departmentName, professionName, className, academyName, campusName, cardId,
    grade.takeIf { it > 0 }?.toString().orEmpty(), schoolingLen.takeIf { it > 0 }?.toString().orEmpty(),
).filter(String::isNotBlank).toSet()

private fun HelloProfile.gradeLine(): String = buildList {
    if (grade > 0) add("$grade 级")
    if (schoolingLen > 0) add("学制 $schoolingLen 年")
}.joinToString(" · ")

private fun HelloProfile.mentorLines(): List<String> = buildList {
    if (counselorName.isNotBlank()) add("辅导员：" + listOf(counselorName, counselorPhone, counselorOffice).filter(String::isNotBlank).joinToString("，"))
    if (classTeacherName.isNotBlank()) add("班主任：" + listOf(classTeacherName, classTeacherPhone).filter(String::isNotBlank).joinToString("，"))
}

// ── 卡片 ────────────────────────────────────────────────────────────────

/** 身份卡：主题色渐变铺底，大字姓名、学号，学院专业一行，其余做成小胶囊。 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun IdentityCard(p: HelloProfile, modifier: Modifier) {
    val cs = MiuixTheme.colorScheme
    Column(
        modifier
            .fillMaxWidth()
            .squircleClip(PROFILE_RADIUS)
            .background(AppCardColor)
            .background(Brush.linearGradient(listOf(cs.primary.copy(alpha = 0.22f), cs.primary.copy(alpha = 0.04f))))
            .padding(18.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.size(52.dp).clip(CircleShape).background(cs.primary), contentAlignment = Alignment.Center) {
                Text(p.name.take(1).ifBlank { "?" }, style = MiuixTheme.textStyles.title3, fontWeight = FontWeight.Bold, color = cs.onPrimary)
            }
            Spacer(Modifier.width(14.dp))
            Column(Modifier.weight(1f)) {
                if (p.name.isNotBlank()) Text(p.name, style = MiuixTheme.textStyles.title2, fontWeight = FontWeight.Bold, color = cs.onSurface)
                if (p.sno.isNotBlank()) Text(p.sno, style = MiuixTheme.textStyles.body2, color = cs.onSurfaceVariantSummary)
            }
        }
        val major = listOf(p.departmentName, p.professionName).filter(String::isNotBlank).joinToString(" · ")
        if (major.isNotBlank()) Text(major, style = MiuixTheme.textStyles.body1, fontWeight = FontWeight.Medium, color = cs.onSurface)
        val chips = listOf(p.gradeLine(), p.className, p.academyName, p.campusName).filter(String::isNotBlank)
        if (chips.isNotEmpty()) {
            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                chips.forEach { chip ->
                    Text(
                        chip,
                        style = MiuixTheme.textStyles.footnote1,
                        fontWeight = FontWeight.Medium,
                        color = cs.primary,
                        modifier = Modifier.clip(RoundedCornerShape(50)).background(cs.primary.copy(alpha = 0.12f))
                            .padding(horizontal = 10.dp, vertical = 4.dp),
                    )
                }
            }
        }
    }
}

@Composable
private fun MentorCard(p: HelloProfile, modifier: Modifier) = InfoCard("我的老师", modifier) {
    if (p.counselorName.isNotBlank()) MentorRow("辅导员", p.counselorName, p.counselorOffice, p.counselorPhone)
    if (p.classTeacherName.isNotBlank()) MentorRow("班主任", p.classTeacherName, "", p.classTeacherPhone)
}

/** 圆角卡片：可选的小标题，内容按 12dp 间距排；内容高度变化时平滑过渡。 */
@Composable
private fun InfoCard(
    title: String?,
    modifier: Modifier = Modifier,
    trailing: (@Composable () -> Unit)? = null,
    content: @Composable ColumnScope.() -> Unit,
) {
    Column(
        modifier
            .fillMaxWidth()
            .squircleClip(PROFILE_RADIUS)
            .background(AppCardColor)
            .animateContentSize()
            .padding(horizontal = 16.dp, vertical = 14.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        if (title != null) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    title,
                    style = MiuixTheme.textStyles.footnote1,
                    fontWeight = FontWeight.Medium,
                    color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                    modifier = Modifier.weight(1f),
                )
                trailing?.invoke()
            }
        }
        content()
    }
}

@Composable
private fun StatusText(text: String) =
    Text(text, style = MiuixTheme.textStyles.body2, color = MiuixTheme.colorScheme.onSurfaceVariantSummary)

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
private fun FieldCell(field: StudentInfoField, copyable: Boolean, modifier: Modifier) {
    val copy = rememberCopyText()
    val value: @Composable () -> Unit = {
        Text(field.value, style = MiuixTheme.textStyles.body1, fontWeight = FontWeight.Medium, color = MiuixTheme.colorScheme.onSurface)
    }
    Column(if (copyable) modifier.copyOnLongPress(field.value, copy) else modifier) {
        Text(field.caption, style = MiuixTheme.textStyles.footnote1, color = MiuixTheme.colorScheme.onSurfaceVariantSummary)
        Spacer(Modifier.height(2.dp))
        if (!copyable && field.value.count(Char::isDigit) >= 7) {
            com.xjtu.toolbox.ui.effect.PrivateContent(
                com.xjtu.toolbox.ui.effect.PrivacyKind.IDENTITY,
                field.caption,
                content = value,
            )
        } else {
            value()
        }
    }
}

/** 个人级一行：默认打码，点一下看全（淡入淡出切换），再点收起。 */
@Composable
private fun MaskedLine(field: StudentInfoField) {
    if (com.xjtu.toolbox.ui.effect.PrivacyVeilPrefs.hides(com.xjtu.toolbox.ui.effect.PrivacyKind.IDENTITY)) {
        Column(Modifier.fillMaxWidth()) {
            Text(field.caption, style = MiuixTheme.textStyles.footnote1, color = MiuixTheme.colorScheme.onSurfaceVariantSummary)
            Spacer(Modifier.height(2.dp))
            com.xjtu.toolbox.ui.effect.PrivateContent(
                com.xjtu.toolbox.ui.effect.PrivacyKind.IDENTITY,
                field.caption,
            ) {
                Text(field.value, style = MiuixTheme.textStyles.body1, fontWeight = FontWeight.Medium, color = MiuixTheme.colorScheme.onSurface)
            }
        }
        return
    }
    var shown by remember(field) { mutableStateOf(false) }
    Row(Modifier.fillMaxWidth().clickable { shown = !shown }, verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text(field.caption, style = MiuixTheme.textStyles.footnote1, color = MiuixTheme.colorScheme.onSurfaceVariantSummary)
            Spacer(Modifier.height(2.dp))
            AnimatedContent(shown, transitionSpec = { fadeIn(tween(180)) togetherWith fadeOut(tween(120)) }, label = "masked") { open ->
                Text(
                    if (open) field.value else StudentInfoPrivacy.maskValue(field.value),
                    style = MiuixTheme.textStyles.body1,
                    fontWeight = FontWeight.Medium,
                    color = MiuixTheme.colorScheme.onSurface,
                )
            }
        }
        Icon(
            if (shown) Icons.Default.VisibilityOff else Icons.Default.Visibility,
            contentDescription = if (shown) "隐藏" else "显示",
            tint = MiuixTheme.colorScheme.onSurfaceVariantSummary,
            modifier = Modifier.size(18.dp),
        )
    }
}

/**
 * 老师一行：身份小字、姓名，下面办公室和号码；有能拨的号码时右边一颗拨号钮（多个号码先选）。
 * 号码长按复制原文（保留分机号）。
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun MentorRow(role: String, name: String, office: String, phone: String) {
    val cs = MiuixTheme.colorScheme
    val dial = rememberPhoneDialer()
    val copy = rememberCopyText()
    val numbers = remember(phone) { phone.toDialableTels() }
    val shownPhone = remember(phone) { phone.withXianAreaCode() }
    var choosing by remember { mutableStateOf(false) }
    Row(verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text(role, style = MiuixTheme.textStyles.footnote1, color = cs.onSurfaceVariantSummary)
            Text(
                name,
                style = MiuixTheme.textStyles.body1,
                fontWeight = FontWeight.SemiBold,
                color = cs.onSurface,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.copyOnLongPress(name, copy),
            )
            val sub = listOf(office, shownPhone).filter(String::isNotBlank).joinToString(" · ")
            if (sub.isNotBlank()) {
                Text(
                    sub,
                    style = MiuixTheme.textStyles.footnote1,
                    color = cs.onSurfaceVariantSummary,
                    modifier = Modifier.copyOnLongPress(shownPhone.ifBlank { office }, copy),
                )
            }
        }
        if (numbers.isNotEmpty()) {
            Box {
                Box(
                    Modifier
                        .size(40.dp)
                        .clip(CircleShape)
                        .background(cs.primary.copy(alpha = 0.12f))
                        .combinedClickable(
                            onClickLabel = if (numbers.size == 1) "拨打 ${numbers[0]}" else "选择号码拨打",
                            onLongClickLabel = "复制号码",
                            onLongClick = { copy(shownPhone) },
                        ) { if (numbers.size == 1) dial(numbers[0]) else choosing = true },
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(Icons.Default.Call, contentDescription = "拨打$role", tint = cs.primary, modifier = Modifier.size(20.dp))
                }
                AppDropdownMenu(expanded = choosing, onDismissRequest = { choosing = false }) {
                    numbers.forEach { number ->
                        AppDropdownMenuItem(text = { Text("拨打 $number") }, onClick = { choosing = false; dial(number) })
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
private fun SensitiveCard(
    sections: StudentInfoSections,
    ss: StudentInfoState,
    modifier: Modifier,
    verify: suspend (String, String) -> DeviceVerificationResult,
) {
    val visible = LocalPageVisible.current.value
    val cs = MiuixTheme.colorScheme
    val revealed = visible && ss.revealedAt != null && ss.current()
    if (!visible) LaunchedEffect(ss) { ss.leavePage() }
    androidx.lifecycle.compose.LifecycleEventEffect(androidx.lifecycle.Lifecycle.Event.ON_STOP) {
        ss.hide()
    }
    var left by remember(ss.revealedAt) { mutableIntStateOf(REVEAL_SECONDS) }
    LaunchedEffect(ss.revealedAt) {
        val start = ss.revealedAt ?: return@LaunchedEffect
        while (left > 0) {
            delay(1_000)
            left = (REVEAL_SECONDS - start.elapsedNow().inWholeSeconds.toInt()).coerceAtLeast(0)
        }
        ss.hide()
    }
    val progress by animateFloatAsState(if (revealed) left / REVEAL_SECONDS.toFloat() else 1f, tween(900), label = "revealLeft")
    InfoCard(
        title = "敏感信息",
        modifier = if (revealed) modifier.sensitive() else modifier,
        trailing = {
            if (revealed) Text("$left 秒后隐藏", style = MiuixTheme.textStyles.footnote2, color = cs.onSurfaceVariantSummary)
            else Icon(Icons.Default.Lock, contentDescription = null, tint = cs.onSurfaceVariantSummary, modifier = Modifier.size(16.dp))
        },
    ) {
        if (revealed) {
            Box(Modifier.fillMaxWidth().height(3.dp).clip(RoundedCornerShape(50)).background(cs.onSurface.copy(alpha = 0.08f))) {
                Box(Modifier.fillMaxWidth(progress).fillMaxHeight().clip(RoundedCornerShape(50)).background(cs.primary))
            }
            if (sections.sensitive.isNotEmpty()) FieldGrid(sections.sensitive, copyable = false)
            sections.restricted.forEach { part ->
                Text(part.title, style = MiuixTheme.textStyles.body2, fontWeight = FontWeight.SemiBold, color = cs.onSurface)
                part.rows.forEach { row ->
                    Column(
                        Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).background(cs.onSurface.copy(alpha = 0.05f)).padding(12.dp),
                    ) { FieldGrid(row, copyable = false) }
                }
            }
            Text("显示期间本页禁止截图", style = MiuixTheme.textStyles.footnote2, color = cs.onSurfaceVariantSummary)
        } else {
            // 占位条：只示意「这里有内容」，宽度固定，不泄露任何长度
            listOf(0.72f, 0.5f, 0.86f).forEach { w ->
                Box(Modifier.fillMaxWidth(w).height(12.dp).clip(RoundedCornerShape(6.dp)).background(cs.onSurface.copy(alpha = 0.07f)))
            }
            Text(
                "证件、出生与住址" + sections.restricted.joinToString("") { "、${it.title}" } + "，系统验证后显示 $REVEAL_SECONDS 秒",
                style = MiuixTheme.textStyles.footnote1,
                color = cs.onSurfaceVariantSummary,
            )
            ss.error?.let { Text(it, style = MiuixTheme.textStyles.footnote1, color = cs.error) }
            if (ss.keyguardMissing) {
                Text("这台手机没设置锁屏密码或指纹，无法验证；请先在系统里设置锁屏", style = MiuixTheme.textStyles.footnote1, color = cs.error)
            }
            TextButton(
                text = "验证后查看",
                onClick = { if (visible) ss.verifyAndReveal(verify) },
                modifier = Modifier.fillMaxWidth(),
                colors = ButtonDefaults.textButtonColorsPrimary(),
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
    private val fetch: suspend () -> StudentInfoDoc?,
    /** 现取成功后存公开级；演示账号不存。 */
    private val save: (StudentInfoDoc) -> Unit,
    cached: StudentInfoDoc?,
    val current: () -> Boolean,
) {
    var doc by mutableStateOf(cached)
    var loading by mutableStateOf(false)
    var error by mutableStateOf<String?>(null)
    /** 敏感项展开的时刻；null = 锁着。 */
    var revealedAt by mutableStateOf<kotlin.time.TimeMark?>(null)
        private set
    var keyguardMissing by mutableStateOf(false)
        private set
    private var checking = false
    private var generation = 0L
    private var pageGeneration = 0L

    fun load() {
        loading = true
        error = null
        scope.launch {
            try {
                val fresh = fetch()
                currentCoroutineContext().ensureActive()
                if (fresh != null && current()) {
                    doc = fresh
                    kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Default) { save(fresh) }
                } else if (doc == null) {
                    error = "暂时取不到学工资料，可能没登录统一认证"
                }
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Exception) {
                if (doc == null) error = "取数失败"
            } finally {
                loading = false
            }
        }
    }

    fun verifyAndReveal(verify: suspend (String, String) -> DeviceVerificationResult) {
        if (checking || !current()) return
        val page = pageGeneration
        checking = true
        keyguardMissing = false
        error = null
        scope.launch {
            try {
                val result = verify("查看敏感信息", "验证后显示证件号、家庭成员等，$REVEAL_SECONDS 秒后自动隐藏")
                currentCoroutineContext().ensureActive()
                if (page != pageGeneration || !current()) return@launch
                keyguardMissing = result == DeviceVerificationResult.MISSING
                if (result != DeviceVerificationResult.VERIFIED) return@launch
                val pending = generation
                val fresh = fetch()
                currentCoroutineContext().ensureActive()
                if (pending != generation || !current()) return@launch
                if (fresh == null) error = "暂时取不到学工资料" else {
                    doc = fresh
                    revealedAt = TimeSource.Monotonic.markNow()
                }
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                error = "暂时取不到学工资料"
            } finally {
                checking = false
            }
        }
    }

    fun leavePage() {
        pageGeneration++
        hide()
    }

    fun hide() {
        generation++
        revealedAt = null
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
        fun of(doc: StudentInfoDoc, shown: Set<String>, cardId: String?): StudentInfoSections {
            val seen = shown.toMutableSet()
            val base = doc.parts.filterNot { it.restricted }.flatMap { it.rows.flatten() }
                .filter { seen.add(it.value) }
            val card = cardId?.takeIf { it.isNotBlank() }
                ?.let { listOf(StudentInfoField("校园卡号", "cardId", it, StudentFieldLevel.PUBLIC)) }.orEmpty()
            return StudentInfoSections(
                public = base.filter { it.level == StudentFieldLevel.PUBLIC } + card,
                personal = base.filter { it.level == StudentFieldLevel.PERSONAL },
                sensitive = base.filter { it.level == StudentFieldLevel.SENSITIVE },
                restricted = doc.parts.filter { it.restricted && it.rows.isNotEmpty() },
            )
        }
    }
}
