package com.xjtu.toolbox.profile

import com.xjtu.toolbox.demo.DemoStudent
import com.xjtu.toolbox.demo.DEMO_UNAVAILABLE
import com.xjtu.toolbox.dev.DemoOptions
import com.xjtu.toolbox.platform.showBriefMessage
import com.xjtu.toolbox.platform.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import com.xjtu.toolbox.ui.sensitive
import androidx.compose.ui.unit.dp
import com.xjtu.toolbox.auth.*
import com.xjtu.toolbox.data.CredentialStore
import com.xjtu.toolbox.error.FriendlyError
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import top.yukonga.miuix.kmp.basic.ButtonDefaults
import top.yukonga.miuix.kmp.basic.Icon
import top.yukonga.miuix.kmp.basic.IconButton
import com.xjtu.toolbox.ui.glass.CouiTopBarScrollBehavior
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.basic.TextButton
import top.yukonga.miuix.kmp.basic.TextField
import top.yukonga.miuix.kmp.overlay.OverlayDialog
import top.yukonga.miuix.kmp.theme.MiuixTheme
import com.xjtu.toolbox.account.AccountActivation
import com.xjtu.toolbox.account.applyDetectedAccountType
import com.xjtu.toolbox.hello.HelloProfileStore
import com.xjtu.toolbox.ywtb.YwtbApi
import com.xjtu.toolbox.account.ProfileLoginCard
import com.xjtu.toolbox.account.ProfileMenuColors
import com.xjtu.toolbox.account.ProfileTabAccount
import com.xjtu.toolbox.account.ProfileTabContent
import com.xjtu.toolbox.nav.AppRoute
import com.xjtu.toolbox.settings.SettingsColors

// ══════════════════════════════════════════
//  Tab 4 — 我的（含统一登录）
// ══════════════════════════════════════════

private val profileMenuColors = ProfileMenuColors(
    teal = SettingsColors.Teal, blue = SettingsColors.Blue,
    indigo = SettingsColors.Indigo, orange = SettingsColors.Orange,
)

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

    ProfileTabContent(
        account = if (isLoggedIn) ProfileTabAccount(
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
            accountCount = accountCount,
            downloadSummary = downloadSummary,
        ) else null,
        colors = profileMenuColors,
        onNavigate = onNavigate,
        onAvatarClick = {
            if (demo != null) showBriefMessage(DEMO_UNAVAILABLE)
            else if (hasCustomAvatar) showAvatarSheet = true
            else avatarPicker.launch(
                PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)
            )
        },
        onLogout = {
            if (demo == null) scope.launch { accountManager.logoutCurrent() }
            else if (!DemoOptions.exit(ctx)) showBriefMessage("保存失败，请重试")
        },
        logoutSummary = "账号和缓存会保留，之后可在「账号管理」一键切回。",
        scrollBehavior = scrollBehavior,
        contentTopPadding = contentTopPadding,
        extraBottomPadding = extraBottomPadding,
    ) { modifier ->
        ProfileLoginCard(
            modifier = modifier,
            hint = "用学号（或手机号）和统一认证密码登录",
            privacyNote = "密码加密保存在本机，只发往学校统一认证",
            isLoggingIn = isLoggingIn,
            loginStage = loginStage,
            loginProgress = loginProgress,
            onLogin = {
                if (username.isBlank() || password.isBlank()) {
                    loginError = "请输入学号和密码"
                } else {
                    loginAllSystems(username, password)
                }
            },
        ) {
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
        }
    }
}
