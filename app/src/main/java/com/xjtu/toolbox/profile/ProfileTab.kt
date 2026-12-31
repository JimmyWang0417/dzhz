package com.xjtu.toolbox.profile

import io.github.dzhz.ui.overlay.DialogButtons
import io.github.dzhz.ui.controls.ButtonPhase
import io.github.dzhz.ui.lists.SettingsIcon
import io.github.dzhz.ui.lists.PreferenceItem
import io.github.dzhz.ui.theme.DzhzTheme
import io.github.dzhz.ui.controls.Icon
import io.github.dzhz.ui.controls.Text
import io.github.dzhz.ui.surface.SolidCard
import androidx.compose.foundation.layout.PaddingValues
import io.github.dzhz.ui.controls.AppIconButton
import com.xjtu.toolbox.demo.DemoStudent
import com.xjtu.toolbox.demo.DEMO_UNAVAILABLE
import com.xjtu.toolbox.dev.DemoOptions
import com.xjtu.toolbox.platform.showBriefMessage
import com.xjtu.toolbox.platform.showFailure
import io.github.dzhz.ui.platform.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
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
import io.github.dzhz.ui.controls.PillButton
import io.github.dzhz.ui.overlay.RoundDialog
import io.github.dzhz.ui.platform.sensitive
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.xjtu.toolbox.auth.*
import io.github.dzhz.ui.motion.enterOnce
import com.xjtu.toolbox.data.CredentialStore
import com.xjtu.toolbox.error.FriendlyError
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import io.github.dzhz.ui.glass.GlassTopBarScrollBehavior
import io.github.dzhz.ui.fields.TextField
import io.github.dzhz.ui.feedback.overScrollVertical
import com.xjtu.toolbox.account.PROFILE_GAP
import com.xjtu.toolbox.account.ProfileAccountsRow
import com.xjtu.toolbox.account.ProfileDownloadsRow
import com.xjtu.toolbox.account.ProfileFeedbackRow
import com.xjtu.toolbox.account.ProfileHeroCard
import com.xjtu.toolbox.account.ProfileMenuGroup
import com.xjtu.toolbox.account.ProfileMenuRow
import com.xjtu.toolbox.account.ProfileSponsorOnce
import com.xjtu.toolbox.account.ProfileTipsRow
import com.xjtu.toolbox.account.AccountActivation
import com.xjtu.toolbox.account.applyDetectedAccountType
import com.xjtu.toolbox.hello.HelloProfileStore
import com.xjtu.toolbox.ywtb.YwtbApi
import com.xjtu.toolbox.nav.AppRoute
import com.xjtu.toolbox.ui.components.BuildNotice
import com.xjtu.toolbox.ui.components.LocalBuildNotices
import com.xjtu.toolbox.app.l10n.AppStrings
import com.xjtu.toolbox.ui.l10n.CommonStrings

// ══════════════════════════════════════════
//  Tab 4 — 我的（含统一登录）
// ══════════════════════════════════════════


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
    scrollBehavior: GlassTopBarScrollBehavior? = null,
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
    val pageVisible = io.github.dzhz.ui.page.LocalPageVisible.current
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
            loginStage = AppStrings.current.profileAuthInProgress
            loginProgress = 0.1f
            try {
                refreshAfterLogin = accountManager.loginFromProfile(user, pwd, loginState.loginAccountType)
            } catch (e: Exception) {
                isLoggingIn = false
                if (e is kotlinx.coroutines.CancellationException) throw e
                // 统一认证明确判了密码错（包括原样重试被拦下），直接说人话
                loginError = if (e is com.xjtu.toolbox.auth.PasswordInvalidatedException) AppStrings.current.profileWrongCredentials
                else FriendlyError.of(e, AppStrings.current.profileLoginAction)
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
        RoundDialog(
            show = true,
            title = AppStrings.current.profileChangeAvatar,
            summary = if (hasCustomAvatar) AppStrings.current.profileAvatarCustomDesc
                      else AppStrings.current.profileAvatarDefaultDesc,
            onDismissRequest = { if (!avatarSaving) showAvatarSheet = false }
        ) {
            Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                PillButton(
                    text = AppStrings.current.profilePickFromAlbum,
                    phase = if (avatarSaving) ButtonPhase.Busy else ButtonPhase.Idle,
                    busyText = AppStrings.current.profileProcessing,
                    onClick = {
                        if (!avatarSaving) {
                            avatarPicker.launch(
                                PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)
                            )
                        }
                    },
                    modifier = Modifier.fillMaxWidth(),
                    primary = true
                )
                Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(12.dp)) {
                    if (hasCustomAvatar) PillButton(
                        text = AppStrings.current.profileRestoreDefaultAvatar,
                        danger = true, tonal = true,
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
                        modifier = Modifier.weight(1f)
                    )
                    PillButton(
                        text = CommonStrings.current.cancel,
                        onClick = { if (!avatarSaving) showAvatarSheet = false },
                        modifier = Modifier.weight(1f)
                    )
                }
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
                    if (stats.downloadingCount > 0) append(AppStrings.current.profileDownloadsRunning(stats.downloadingCount))
                    if (stats.completedCount > 0) {
                        if (isNotEmpty()) append(" · ")
                        append(AppStrings.current.profileDownloadsDone(stats.completedCount))
                    }
                    if (lms > 0) {
                        if (isNotEmpty()) append(" · ")
                        append(AppStrings.current.profileDownloadsLms(lms))
                    }
                    if (isEmpty()) append(AppStrings.current.profileDownloadsNone)
                }
            }.getOrNull()
        }
    }

    val displayName = helloProfile?.name?.takeIf { it.isNotBlank() }
        ?: loginState.ywtbUserInfo?.userName ?: loginState.cachedNickname ?: loginState.activeUsername
    com.xjtu.toolbox.ui.components.ReportToPidai(
        title = AppStrings.current.profileTabTitle,
        screenshotAllowed = { loginState.isLoggedIn },
    ) {
        if (!loginState.isLoggedIn) return@ReportToPidai "未登录统一身份认证，页面上有账号密码输入框。" // l10n-ignore
        com.xjtu.toolbox.ui.components.pidaiSnapshot {
            note("已登录：$displayName（${loginState.activeUsername}，${loginState.accountType.displayName}）") // l10n-ignore
            helloProfile?.let { p ->
                val parts = listOfNotNull(
                    p.departmentName.takeIf { it.isNotBlank() },
                    p.academyName.takeIf { it.isNotBlank() },
                    p.professionName.takeIf { it.isNotBlank() },
                    p.className.takeIf { it.isNotBlank() },
                    p.campusName.takeIf { it.isNotBlank() },
                )
                if (parts.isNotEmpty()) note("学籍：" + parts.joinToString("｜")) // l10n-ignore
            }
            downloadSummary?.let { note("下载：$it") } // l10n-ignore
            if (accountCount > 0) note("已保存账号：$accountCount 个") // l10n-ignore
        }
    }

    // ── UI ──
    val scroll = io.github.dzhz.ui.glass.rememberReportedScrollState(scrollBehavior)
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
                modifier = Modifier.enterOnce(),
            )
            Spacer(Modifier.height(PROFILE_GAP))

            if (!isLoggedIn) {
                // ━━ 未登录 → 登录表单 ━━
                SolidCard(Modifier.enterOnce().fillMaxWidth(), padding = PaddingValues(20.dp)) {
                    Text(AppStrings.current.profileLoginTitle, style = DzhzTheme.type.title, fontWeight = FontWeight.Bold)
                    Text(
                        AppStrings.current.profileLoginSubtitle,
                        style = DzhzTheme.type.note,
                        color = DzhzTheme.colors.muted
                    )
                    BuildNotice(LocalBuildNotices.current.login, Modifier.padding(top = 12.dp))
                    Spacer(Modifier.height(18.dp))
                    TextField(
                        value = username,
                        onValueChange = { username = it; loginError = null },
                        label = AppStrings.current.profileUsernameLabel,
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
                        label = AppStrings.current.profilePasswordLabel,
                        singleLine = true,
                        enabled = !isLoggingIn,
                        modifier = Modifier.fillMaxWidth().sensitive(),
                        visualTransformation = if (passwordVisible) androidx.compose.ui.text.input.VisualTransformation.None else PasswordVisualTransformation(),
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
                        trailingIcon = {
                            AppIconButton(onClick = { passwordVisible = !passwordVisible }, modifier = Modifier.padding(end = 8.dp)) {
                                Icon(
                                    if (passwordVisible) Icons.Default.Visibility else Icons.Default.VisibilityOff,
                                    contentDescription = if (passwordVisible) AppStrings.current.profileHidePassword else AppStrings.current.profileShowPassword
                                )
                            }
                        }
                    )
                    if (loginError != null) {
                        Spacer(Modifier.height(6.dp))
                        Text(loginError!!, color = DzhzTheme.colors.danger, style = DzhzTheme.type.note, modifier = Modifier.padding(start = 4.dp))
                    }
                    Spacer(Modifier.height(18.dp))
                    PillButton(
                        AppStrings.current.profileLoginBtn,
                        {
                            if (username.isBlank() || password.isBlank()) loginError = AppStrings.current.profileCredentialsRequired
                            else loginAllSystems(username, password)
                        },
                        Modifier.fillMaxWidth(), primary = true,
                        phase = if (isLoggingIn) ButtonPhase.Busy else ButtonPhase.Idle, progress = { loginProgress }, busyText = loginStage,
                    )
                    Spacer(Modifier.height(12.dp))
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.Center, verticalAlignment = Alignment.CenterVertically) {
                        Icon(Icons.Default.Lock, null, Modifier.size(12.dp), tint = DzhzTheme.colors.muted.copy(alpha = 0.6f))
                        Spacer(Modifier.width(4.dp))
                        Text(
                            AppStrings.current.profilePasswordLocalHint,
                            style = DzhzTheme.type.note,
                            color = DzhzTheme.colors.muted.copy(alpha = 0.6f),
                            textAlign = TextAlign.Center,
                        )
                    }
                }
                Spacer(Modifier.height(PROFILE_GAP))
                // 没登录的多半是新人：小贴士单独一组放在最前
                ProfileMenuGroup(Modifier.enterOnce()) { ProfileTipsRow(TINT_ORANGE, onNavigate) }

                Spacer(Modifier.height(PROFILE_GAP))
                ProfileMenuGroup(Modifier.enterOnce()) {
                    ProfileFeedbackRow(TINT_BLUE, onNavigate)
                }
            } else {
                // ━━ 已登录 ━━
                // #857：个人档案是独立功能页，这里只留入口
                ProfileMenuGroup(Modifier.enterOnce()) {
                    ProfileMenuRow(
                        Icons.Default.School, TINT_BLUE, AppStrings.current.profileStudentInfoTitle,
                        onClick = { onNavigate(AppRoute.StudentInfo) },
                        subtitle = AppStrings.current.profileStudentInfoSubtitle,
                        route = AppRoute.StudentInfo,
                    )
                }
                Spacer(Modifier.height(PROFILE_GAP))

                // #720：在读证明收进首页「证明材料」，这里不再单列

                ProfileMenuGroup(Modifier.enterOnce()) {
                    ProfileAccountsRow(TINT_INDIGO, accountCount, onNavigate)
                    ProfileDownloadsRow(TINT_ORANGE, downloadSummary, onNavigate)
                    ProfileMenuRow(
                        Icons.Default.Extension, TINT_TEAL, AppStrings.current.profilePluginsTitle,
                        onClick = { onNavigate(AppRoute.Plugins) },
                        subtitle = AppStrings.current.profilePluginsSubtitle,
                        route = AppRoute.Plugins,
                    )
                    ProfileTipsRow(TINT_ORANGE, onNavigate)
                }
                Spacer(Modifier.height(PROFILE_GAP))
                ProfileMenuGroup(Modifier.enterOnce()) {
                    ProfileFeedbackRow(TINT_BLUE, onNavigate)
                }
                if (demo == null) ProfileSponsorOnce(TINT_ORANGE, onNavigate, Modifier.enterOnce(), gap = PROFILE_GAP)
                Spacer(Modifier.height(PROFILE_GAP))

                // 退出登录单独一张：危险操作不和日常入口挤在一组里
                val showLogoutDialog = remember { mutableStateOf(false) }
                ProfileMenuGroup(Modifier.enterOnce()) {
                    PreferenceItem(AppStrings.current.profileLogout, icon = { SettingsIcon(Icons.AutoMirrored.Filled.Logout, DzhzTheme.colors.danger) }, danger = true, onClick = { showLogoutDialog.value = true })
                }

                if (showLogoutDialog.value) {
                    BackHandler { showLogoutDialog.value = false }
                    RoundDialog(
                        show = showLogoutDialog.value,
                        title = AppStrings.current.profileLogoutConfirmTitle,
                        summary = AppStrings.current.profileLogoutConfirmBody,
                        onDismissRequest = { showLogoutDialog.value = false }
                    ) {
                        DialogButtons(
                            AppStrings.current.profileLogout,
                            {
                                showLogoutDialog.value = false
                                if (demo == null) scope.launch { accountManager.logoutCurrent() }
                                else if (!DemoOptions.exit(ctx)) showFailure(AppStrings.current.profileSaveFailedRetry)
                            },
                            cancel = CommonStrings.current.cancel,
                            onCancel = { showLogoutDialog.value = false },
                            danger = true,
                        )
                    }
                }
            }
        }

        Spacer(Modifier.height(PROFILE_GAP + extraBottomPadding))
    }
}
