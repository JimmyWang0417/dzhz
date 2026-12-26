package com.xjtu.toolbox.profile

import com.xjtu.toolbox.demo.DemoStudent
import com.xjtu.toolbox.demo.DEMO_UNAVAILABLE
import com.xjtu.toolbox.dev.DemoOptions
import com.xjtu.toolbox.platform.showBriefMessage
import com.xjtu.toolbox.platform.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Logout
import androidx.compose.material.icons.filled.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import com.xjtu.toolbox.ui.sensitive
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.xjtu.toolbox.auth.*
import com.xjtu.toolbox.ui.components.AppCardColor
import com.xjtu.toolbox.ui.components.BuildNotice
import com.xjtu.toolbox.ui.components.LocalBuildNotices
import com.xjtu.toolbox.ui.components.CouiPreferenceSpec
import com.xjtu.toolbox.ui.components.enterOnce
import com.xjtu.toolbox.data.CredentialStore
import com.xjtu.toolbox.error.FriendlyError
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import top.yukonga.miuix.kmp.basic.Button
import top.yukonga.miuix.kmp.basic.ButtonDefaults
import top.yukonga.miuix.kmp.basic.CircularProgressIndicator
import top.yukonga.miuix.kmp.basic.Icon
import top.yukonga.miuix.kmp.basic.IconButton
import com.xjtu.toolbox.ui.components.LinearProgressIndicator
import top.yukonga.miuix.kmp.basic.ProgressIndicatorDefaults
import com.xjtu.toolbox.ui.glass.CouiTopBarScrollBehavior
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.basic.TextButton
import com.xjtu.toolbox.ui.components.TextField
import top.yukonga.miuix.kmp.overlay.OverlayDialog
import top.yukonga.miuix.kmp.squircle.squircleClip
import top.yukonga.miuix.kmp.theme.MiuixTheme
import com.xjtu.toolbox.ui.components.overScrollVertical
import com.xjtu.toolbox.account.PROFILE_GAP
import com.xjtu.toolbox.account.PROFILE_RADIUS
import com.xjtu.toolbox.account.ProfileAccountsRow
import com.xjtu.toolbox.account.ProfileDownloadsRow
import com.xjtu.toolbox.account.ProfileFeedbackRow
import com.xjtu.toolbox.account.ProfileHeroCard
import com.xjtu.toolbox.account.ProfileMenuGroup
import com.xjtu.toolbox.account.ProfileMenuRow
import com.xjtu.toolbox.account.ProfileTipsRow
import com.xjtu.toolbox.account.AccountActivation
import com.xjtu.toolbox.account.applyDetectedAccountType
import com.xjtu.toolbox.hello.HelloProfileStore
import com.xjtu.toolbox.ywtb.YwtbApi
import com.xjtu.toolbox.account.profilePressOverlay
import com.xjtu.toolbox.nav.AppRoute

// ══════════════════════════════════════════
//  Tab 4 — 我的（含统一登录）
// ══════════════════════════════════════════

/** 同一组菜单行之间的细线：直接用设置页那条共享的实现（1px、从文字起点开始）。 */
@Composable
private fun MenuDivider() = com.xjtu.toolbox.ui.components.CouiSectionDivider()

// 图标配色与设置页同一套固定色板，不跟主题色走：主题色可能被设成黑色这类极端色，
// 跟着它走时有的图标底块看得见、有的看不见，一页里就不齐了
private val TINT_TEAL = com.xjtu.toolbox.settings.SettingsColors.Teal
private val TINT_BLUE = com.xjtu.toolbox.settings.SettingsColors.Blue
private val TINT_INDIGO = com.xjtu.toolbox.settings.SettingsColors.Indigo
private val TINT_ORANGE = com.xjtu.toolbox.settings.SettingsColors.Orange

@Composable
internal fun ProfileTab(
    loginState: AppLoginState,
    credentialStore: CredentialStore,
    accountManager: com.xjtu.toolbox.account.AccountManager,
    onNavigate: (AppRoute) -> Unit,
    demo: DemoStudent? = null,
    scrollBehavior: CouiTopBarScrollBehavior? = null,
    /** 悬浮底栏的总占位高度（= MainScreen 的 floatingBarReserve）：底栏浮在内容之上，页面末尾得自己留出来。 */
    extraBottomPadding: androidx.compose.ui.unit.Dp = 0.dp,
    onWarmupRequest: () -> Unit = {},
    contentTopPadding: androidx.compose.ui.unit.Dp = 0.dp,
) {
    val scope = rememberCoroutineScope()
    val isLoggedIn = demo != null || loginState.isLoggedIn
    val activeUsername = demo?.studentId ?: loginState.activeUsername

    // 登录表单状态
    var username by remember { mutableStateOf("") }
    var password by remember { mutableStateOf("") }
    var isLoggingIn by remember { mutableStateOf(false) }
    var refreshAfterLogin by remember { mutableStateOf<AccountActivation?>(null) }
    var loginError by remember { mutableStateOf<String?>(null) }
    var loginProgress by remember { mutableStateOf(0f) }   // 0.0 ~ 1.0
    var loginStage by remember { mutableStateOf("") }       // 当前步骤描述

    // ── 个人档案（hello.xjtu.edu.cn）──
    // 缓存优先：进页面先把磁盘上的读出来立刻渲染，再按新鲜度决定要不要静默刷新，
    // 全程不阻塞 UI，也不显示加载态——拿不到就退回原有的 YWTB 基础信息。
    val ctx = LocalContext.current
    // 只在副作用里等它变真，组合里不读（读了整页每次切底栏都重组）
    val pageVisible = com.xjtu.toolbox.ui.components.LocalPageVisible.current
    var helloProfile by remember(loginState.accountId) {
        mutableStateOf(if (demo != null) com.xjtu.toolbox.hello.HelloProfile(
            name = demo.name, sno = demo.studentId, departmentName = demo.department,
            professionName = demo.major, className = demo.className, academyName = demo.academy,
            campusName = demo.campus, grade = demo.grade, schoolingLen = demo.schoolingYears, cardId = demo.cardNumber,
        ) else loginState.accountId.takeIf { it.isNotBlank() }?.let { HelloProfileStore.cached(ctx, it) })
    }
    // 头像在下面的 LaunchedEffect 里于 IO 线程解码，组合时不读盘
    var helloAvatar by remember(loginState.accountId) { mutableStateOf<android.graphics.Bitmap?>(null) }

    /**
     * 学工档案拿到的姓名同时记成账号昵称。档案缓存在 cacheDir，会被系统清理、升级清缓存
     * 抹掉；昵称以前只从一网通办来，而一网通办经常登不上，两头都落空时"我的"页就只剩学号。
     */
    fun rememberRealName(accountId: String, name: String?) {
        if (name.isNullOrBlank() || name == loginState.cachedNickname) return
        loginState.cachedNickname = name
        credentialStore.saveNickname(name)
        accountManager.updateNickname(accountId, name)
    }
    // ── 自定义头像 ──
    // 默认仍是学工证件照，用户点头像可换成自己的图；换完只刷新这一处 state，不动档案缓存。
    var showAvatarSheet by remember { mutableStateOf(false) }
    var hasCustomAvatar by remember {
        mutableStateOf(demo == null && HelloProfileStore.hasCustomAvatar(ctx))
    }
    var avatarSaving by remember { mutableStateOf(false) }
    /** 用户自己换 / 恢复头像的次数，头像只在它变化时弹一下。 */
    var avatarVersion by remember { mutableIntStateOf(0) }
    // 选中的图先交给裁剪器，确认后才落盘。直接存原图的话，非正方形的照片
    // 会被显示侧的圆形裁切成随机的一块（多数人截图都是竖的，脸正好在圈外）。
    var avatarCropUri by remember { mutableStateOf<android.net.Uri?>(null) }
    val avatarPicker = rememberLauncherForActivityResult(
        ActivityResultContracts.PickVisualMedia()
    ) { uri ->
        if (uri == null || demo != null || DemoOptions.isActive()) return@rememberLauncherForActivityResult
        avatarCropUri = uri
    }

    suspend fun refreshHello(activation: AccountActivation, force: Boolean = false) {
        val profile = HelloProfileStore.ensure(ctx, accountManager, force = force, expected = activation)
            ?: return
        val avatar = withContext(Dispatchers.IO) { HelloProfileStore.cachedAvatarFor(ctx, activation.accountId) }
        accountManager.withActivation(activation) {
            helloProfile = profile
            helloAvatar = avatar
            rememberRealName(activation.accountId, profile.name)
        }
    }

    suspend fun refreshYwtb(activation: AccountActivation) = withContext<Unit>(Dispatchers.IO) {
        if (loginState.ywtbUserInfo != null || !accountManager.isCurrentActivation(activation)) return@withContext
        try {
            val site = accountManager.sessionManager.ensureSite(LoginType.YWTB)
            val info = YwtbApi(site).getUserInfo()
            accountManager.withActivation(activation) {
                if (loginState.ywtbUserInfo != null) return@withActivation
                loginState.ywtbUserInfo = info
                rememberRealName(activation.accountId, info.userName)
                applyDetectedAccountType(ctx, loginState, activation.accountId, info.identityTypeName)
            }
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (e: Exception) {
            android.util.Log.w("ProfileTab", "YWTB profile refresh failed", e)
        }
    }

    val accountId = loginState.accountId
    LaunchedEffect(accountId, isLoggingIn) {
        // 等登录流程交出本次激活，再用新账号这一轮组合的档案和头像状态刷新。
        if (demo != null || isLoggingIn || accountId.isBlank()) return@LaunchedEffect
        accountManager.captureActivation()?.takeIf { it.accountId == accountId }?.let { initial ->
            val avatar = withContext(Dispatchers.IO) { HelloProfileStore.cachedAvatarFor(ctx, accountId) }
            accountManager.withActivation(initial) {
                helloAvatar = avatar
                hasCustomAvatar = HelloProfileStore.hasCustomAvatar(ctx)
            }
        }
        val justLoggedIn = refreshAfterLogin?.takeIf { it.accountId == accountId }
        if (justLoggedIn == null || !accountManager.isCurrentActivation(justLoggedIn)) {
            androidx.compose.runtime.snapshotFlow { pageVisible.value }.first { it }
        }
        val activation = accountManager.captureActivation()?.takeIf { it.accountId == accountId }
            ?: return@LaunchedEffect
        launch { refreshHello(activation, force = activation == justLoggedIn) }
        launch { refreshYwtb(activation) }
    }

    // 智能登录：JWXT→核心登录→YWTB后台
    fun loginAllSystems(user: String, pwd: String) {
        val user = user.trim()
        isLoggingIn = true
        loginError = null
        loginProgress = 0f

        scope.launch {
            loginStage = "认证中…"
            loginProgress = 0.1f
            try {
                refreshAfterLogin = accountManager.loginFromProfile(loginState, user, pwd)
            } catch (e: Exception) {
                isLoggingIn = false
                if (e is kotlinx.coroutines.CancellationException) throw e
                // 熔断已上＝CAS 明确判了密码错（包括原样重试被熔断拦下），直接说人话
                loginError = if (loginState.passwordInvalidatedLatch) "学号或密码错误，请检查后再试"
                else FriendlyError.of(e, "登录")
                return@launch
            }

            loginProgress = 1f
            isLoggingIn = false
            onWarmupRequest()
        }
    }

    // ── 头像裁剪 ──
    avatarCropUri?.let { cropUri ->
        com.xjtu.toolbox.ui.components.AvatarCropDialog(
            uri = cropUri,
            onCancel = { avatarCropUri = null },
            onConfirm = { bitmap ->
                avatarCropUri = null
                avatarSaving = true
                scope.launch {
                    val ok = com.xjtu.toolbox.hello.HelloProfileStore
                        .saveCustomAvatarBitmap(ctx, bitmap)
                    if (ok) {
                        helloAvatar = com.xjtu.toolbox.hello.HelloProfileStore.cachedAvatar(ctx)
                        hasCustomAvatar = true
                        avatarVersion++
                    }
                    avatarSaving = false
                    showAvatarSheet = false
                }
            },
        )
    }

    // ── 换头像弹窗 ──
    if (showAvatarSheet) {
        BackHandler { if (!avatarSaving) showAvatarSheet = false }
        OverlayDialog(
            show = true,
            title = "更换头像",
            summary = if (hasCustomAvatar) "只保存在本机，不会修改学校系统里的照片。可重新选择，或恢复为证件照。"
                      else "默认使用学工系统证件照。换成自己的图片只在本机生效，不会修改学校系统里的照片。",
            onDismissRequest = { if (!avatarSaving) showAvatarSheet = false }
        ) {
            Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                TextButton(
                    text = if (avatarSaving) "处理中…" else "从相册选择",
                    onClick = {
                        if (!avatarSaving) {
                            avatarPicker.launch(
                                PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)
                            )
                        }
                    },
                    modifier = Modifier.fillMaxWidth(),
                    colors = ButtonDefaults.textButtonColorsPrimary()
                )
                if (hasCustomAvatar) {
                    TextButton(
                        text = "恢复默认头像",
                        colors = ButtonDefaults.textButtonColors(
                            color = MiuixTheme.colorScheme.error.copy(alpha = 0.10f),
                            textColor = MiuixTheme.colorScheme.error,
                        ),
                        onClick = {
                            if (!avatarSaving) {
                                com.xjtu.toolbox.hello.HelloProfileStore.clearCustomAvatar(ctx)
                                hasCustomAvatar = false
                                showAvatarSheet = false
                                scope.launch {
                                    helloAvatar = com.xjtu.toolbox.hello.HelloProfileStore.cachedAvatar(ctx)
                                    avatarVersion++
                                }
                            }
                        },
                        modifier = Modifier.fillMaxWidth()
                    )
                }
                TextButton(
                    text = "取消",
                    onClick = { if (!avatarSaving) showAvatarSheet = false },
                    modifier = Modifier.fillMaxWidth()
                )
            }
        }
    }

    // 账号数、下载统计都在后台读一次：以前 accountCount() 直接写在组合里，每次重组都解析一遍加密账号库
    val accountCount by produceState(0, loginState.accountId, DemoOptions.added) {
        value = withContext(Dispatchers.IO) { runCatching { accountManager.accountCount() }.getOrDefault(0) } + if (DemoOptions.added) 1 else 0
    }
    val downloadSummary by produceState<String?>(null, loginState.isLoggedIn) {
        if (demo != null || !loginState.isLoggedIn) return@produceState
        value = withContext(Dispatchers.IO) {
            runCatching {
                val stats = com.xjtu.toolbox.media.AppDownloadManager.getInstance(ctx).getDownloadStats()
                val lms = com.xjtu.toolbox.lms.LmsDownloadStore.getAll(ctx).size
                buildString {
                    if (stats.downloadingCount > 0) append("${stats.downloadingCount} 个下载中")
                    if (stats.completedCount > 0) {
                        if (isNotEmpty()) append(" · ")
                        append("${stats.completedCount} 个已完成")
                    }
                    if (lms > 0) {
                        if (isNotEmpty()) append(" · ")
                        append("$lms 个课件")
                    }
                    if (isEmpty()) append("暂无下载")
                }
            }.getOrNull()
        }
    }

    val displayName = helloProfile?.name?.takeIf { it.isNotBlank() }
        ?: loginState.ywtbUserInfo?.userName ?: loginState.cachedNickname ?: loginState.activeUsername
    com.xjtu.toolbox.ui.components.ReportToPidai(
        title = "我的",
        screenshotAllowed = { loginState.isLoggedIn },
    ) {
        if (!loginState.isLoggedIn) return@ReportToPidai "未登录统一身份认证，页面上有账号密码输入框。"
        com.xjtu.toolbox.ui.components.pidaiSnapshot {
            note("已登录：$displayName（${loginState.activeUsername}，${loginState.accountType.displayName}）")
            helloProfile?.let { p ->
                val parts = listOfNotNull(
                    p.departmentName.takeIf { it.isNotBlank() },
                    p.academyName.takeIf { it.isNotBlank() },
                    p.professionName.takeIf { it.isNotBlank() },
                    p.className.takeIf { it.isNotBlank() },
                    p.campusName.takeIf { it.isNotBlank() },
                )
                if (parts.isNotEmpty()) note("学籍：" + parts.joinToString("｜"))
            }
            downloadSummary?.let { note("下载：$it") }
            if (accountCount > 0) note("已保存账号：$accountCount 个")
        }
    }

    // ── UI ──
    val scroll = com.xjtu.toolbox.ui.glass.rememberReportedScrollState(scrollBehavior)
    Column(
        Modifier
            .fillMaxSize()
            // 顶栏的连接挂在回弹里面（#958）：下拉的余量先给顶栏展开大标题，剩下的才给回弹。
            // 挂在外面时余量先被回弹吃光——这一页内容只比一屏长一点，上滑全被折叠吃掉、正文从没滚过，
            // 「回到顶部」的位置上报也就不会把标题拉回来，大标题收起后再也展不开
            .overScrollVertical()
            .then(if (scrollBehavior != null) Modifier.nestedScroll(scrollBehavior.nestedScrollConnection) else Modifier)
            .verticalScroll(scroll)
    ) {
        // 玻璃顶栏：内容铺到顶栏下面，留白放在滚动内容里
        Spacer(Modifier.height(contentTopPadding))
        Column(
            Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp)
                .padding(top = 8.dp),
        ) {
            ProfileHeroCard(
                isLoggedIn = isLoggedIn,
                name = displayName,
                // 学号和专业各占一行；专业太长时自己吃省略号
                subtitle = listOfNotNull(activeUsername, helloProfile?.professionName?.takeIf { it.isNotBlank() })
                    .joinToString("\n"),
                // 书院 + 班级（academyName 是书院，学院是 departmentName）；年级从学号就能看出来，不放
                tags = listOfNotNull(
                    helloProfile?.academyName?.takeIf { it.isNotBlank() },
                    helloProfile?.className?.takeIf { it.isNotBlank() },
                ),
                avatar = remember(helloAvatar) { helloAvatar?.asImageBitmap() },
                avatarVersion = avatarVersion,
                onAvatarClick = {
                    if (demo != null) showBriefMessage(DEMO_UNAVAILABLE)
                    else if (hasCustomAvatar) showAvatarSheet = true
                    else avatarPicker.launch(
                        PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)
                    )
                },
                onClick = { onNavigate(AppRoute.Accounts) },
                modifier = Modifier.enterOnce(0),
            )
            Spacer(Modifier.height(PROFILE_GAP))

            if (!isLoggedIn) {
                // ━━ 未登录 → 登录表单 ━━
                Column(
                    Modifier
                        .enterOnce(1)
                        .fillMaxWidth()
                        .squircleClip(PROFILE_RADIUS)
                        .background(AppCardColor)
                        .padding(20.dp)
                ) {
                    Text("统一身份认证", style = MiuixTheme.textStyles.title4, fontWeight = FontWeight.Bold)
                    Text(
                        "用学号（或手机号）和统一认证密码登录",
                        style = MiuixTheme.textStyles.footnote1,
                        color = MiuixTheme.colorScheme.onSurfaceVariantSummary
                    )
                    BuildNotice(LocalBuildNotices.current.login, Modifier.padding(top = 12.dp))
                    Spacer(Modifier.height(18.dp))
                    TextField(
                        value = username,
                        onValueChange = { username = it; loginError = null },
                        label = "学号 / 手机号",
                        singleLine = true,
                        enabled = !isLoggingIn,
                        modifier = Modifier.fillMaxWidth(),
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Text)
                    )
                    Spacer(Modifier.height(12.dp))
                    var passwordVisible by remember { mutableStateOf(false) }
                    TextField(
                        value = password,
                        onValueChange = { password = it; loginError = null },
                        label = "密码",
                        singleLine = true,
                        enabled = !isLoggingIn,
                        modifier = Modifier.fillMaxWidth().sensitive(),
                        visualTransformation = if (passwordVisible) androidx.compose.ui.text.input.VisualTransformation.None else PasswordVisualTransformation(),
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
                        trailingIcon = {
                            IconButton(onClick = { passwordVisible = !passwordVisible }, modifier = Modifier.padding(end = 8.dp)) {
                                Icon(
                                    if (passwordVisible) Icons.Default.Visibility else Icons.Default.VisibilityOff,
                                    contentDescription = if (passwordVisible) "隐藏密码" else "显示密码"
                                )
                            }
                        }
                    )
                    if (loginError != null) {
                        Spacer(Modifier.height(6.dp))
                        Text(loginError!!, color = MiuixTheme.colorScheme.error, style = MiuixTheme.textStyles.footnote1, modifier = Modifier.padding(start = 4.dp))
                    }
                    Spacer(Modifier.height(18.dp))
                    Button(
                        onClick = {
                            if (username.isBlank() || password.isBlank()) {
                                loginError = "请输入学号和密码"
                                return@Button
                            }
                            loginAllSystems(username, password)
                        },
                        modifier = Modifier.fillMaxWidth().height(50.dp),
                        enabled = !isLoggingIn,
                        colors = ButtonDefaults.buttonColorsPrimary(),
                    ) {
                        if (isLoggingIn) {
                            CircularProgressIndicator(
                                size = 20.dp,
                                colors = ProgressIndicatorDefaults.progressIndicatorColors(
                                    foregroundColor = MiuixTheme.colorScheme.onPrimary
                                ),
                                strokeWidth = 2.dp
                            )
                            Spacer(Modifier.width(12.dp))
                            Text(loginStage, color = MiuixTheme.colorScheme.onPrimary)
                        } else {
                            Text("登录", style = MiuixTheme.textStyles.subtitle, color = MiuixTheme.colorScheme.onPrimary)
                        }
                    }
                    if (isLoggingIn) {
                        Spacer(Modifier.height(14.dp))
                        val animatedProgress by animateFloatAsState(
                            targetValue = loginProgress,
                            animationSpec = tween(320, easing = androidx.compose.animation.core.FastOutSlowInEasing),
                            label = "loginProgress"
                        )
                        LinearProgressIndicator(
                            progress = animatedProgress,
                            modifier = Modifier.fillMaxWidth(),
                            colors = ProgressIndicatorDefaults.progressIndicatorColors(
                                backgroundColor = MiuixTheme.colorScheme.surfaceVariant
                            )
                        )
                    }
                    Spacer(Modifier.height(12.dp))
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.Center, verticalAlignment = Alignment.CenterVertically) {
                        Icon(Icons.Default.Lock, null, Modifier.size(12.dp), tint = MiuixTheme.colorScheme.onSurfaceVariantSummary.copy(alpha = 0.6f))
                        Spacer(Modifier.width(4.dp))
                        Text(
                            "密码加密保存在本机，只发往学校统一认证",
                            style = MiuixTheme.textStyles.footnote2,
                            color = MiuixTheme.colorScheme.onSurfaceVariantSummary.copy(alpha = 0.6f),
                            textAlign = TextAlign.Center,
                        )
                    }
                }
                Spacer(Modifier.height(PROFILE_GAP))
                // 没登录的多半是新人：小贴士单独一组放在最前
                ProfileMenuGroup(Modifier.enterOnce(2)) { ProfileTipsRow(TINT_ORANGE, onNavigate) }

                Spacer(Modifier.height(PROFILE_GAP))
                ProfileMenuGroup(Modifier.enterOnce(2)) {
                    ProfileFeedbackRow(TINT_BLUE, onNavigate)
                }
            } else {
                // ━━ 已登录 ━━
                // #857：个人档案是独立功能页，这里只留入口
                ProfileMenuGroup(Modifier.enterOnce(1)) {
                    ProfileMenuRow(
                        Icons.Default.School, TINT_BLUE, "个人档案",
                        onClick = { onNavigate(AppRoute.StudentInfo) },
                        subtitle = "学籍、老师与联系方式",
                        route = AppRoute.StudentInfo,
                    )
                }
                Spacer(Modifier.height(PROFILE_GAP))

                // #720：在读证明收进首页「证明材料」，这里不再单列

                ProfileMenuGroup(Modifier.enterOnce(3)) {
                    ProfileAccountsRow(TINT_INDIGO, accountCount, onNavigate)
                    MenuDivider()
                    ProfileDownloadsRow(TINT_ORANGE, downloadSummary, onNavigate)
                    MenuDivider()
                    ProfileMenuRow(
                        Icons.Default.Extension, TINT_TEAL, "插件",
                        onClick = { onNavigate(AppRoute.Plugins) },
                        subtitle = "安装与管理功能扩展",
                        route = AppRoute.Plugins,
                    )
                    MenuDivider()
                    ProfileTipsRow(TINT_ORANGE, onNavigate)
                }
                Spacer(Modifier.height(PROFILE_GAP))
                ProfileMenuGroup(Modifier.enterOnce(4)) {
                    ProfileFeedbackRow(TINT_BLUE, onNavigate)
                }
                Spacer(Modifier.height(PROFILE_GAP))

                // 退出登录单独一张：危险操作不和日常入口挤在一组里
                val showLogoutDialog = remember { mutableStateOf(false) }
                ProfileMenuGroup(Modifier.enterOnce(5)) {
                    Box(
                        Modifier
                            .fillMaxWidth()
                            .defaultMinSize(minHeight = CouiPreferenceSpec.rowMinHeight)
                            .profilePressOverlay { showLogoutDialog.value = true },
                        contentAlignment = Alignment.Center,
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Icon(
                                Icons.AutoMirrored.Filled.Logout,
                                null,
                                Modifier.size(CouiPreferenceSpec.iconSize),
                                tint = MiuixTheme.colorScheme.error,
                            )
                            Spacer(Modifier.width(CouiPreferenceSpec.iconSpacing))
                            Text(
                                "退出登录",
                                fontSize = CouiPreferenceSpec.titleSize,
                                fontWeight = FontWeight.Medium,
                                color = MiuixTheme.colorScheme.error,
                            )
                        }
                    }
                }

                if (showLogoutDialog.value) {
                    BackHandler { showLogoutDialog.value = false }
                    OverlayDialog(
                        show = showLogoutDialog.value,
                        title = "确认退出",
                        summary = "账号和缓存会保留，之后可在「账号管理」一键切回。",
                        onDismissRequest = { showLogoutDialog.value = false }
                    ) {
                        Row(Modifier.fillMaxWidth()) {
                            TextButton(
                                text = "取消",
                                onClick = { showLogoutDialog.value = false },
                                modifier = Modifier.weight(1f)
                            )
                            Spacer(Modifier.width(20.dp))
                            TextButton(
                                text = "退出登录",
                                onClick = {
                                    showLogoutDialog.value = false
                                    if (demo == null) scope.launch { accountManager.logoutCurrent() }
                                    else if (!DemoOptions.exit(ctx)) showBriefMessage("保存失败，请重试")
                                },
                                modifier = Modifier.weight(1f),
                                colors = com.xjtu.toolbox.ui.components.appDangerTextButtonColors()
                            )
                        }
                    }
                }
            }
        }

        Spacer(Modifier.height(PROFILE_GAP + extraBottomPadding))
    }
}
