package com.xjtu.toolbox.profile

import com.xjtu.toolbox.demo.DemoStudent
import com.xjtu.toolbox.demo.DEMO_UNAVAILABLE
import com.xjtu.toolbox.dev.DemoOptions
import com.xjtu.toolbox.platform.showBriefMessage
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.*
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import com.xjtu.toolbox.auth.*
import com.xjtu.toolbox.data.CredentialStore
import com.xjtu.toolbox.error.FriendlyError
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import com.xjtu.toolbox.ui.glass.CouiTopBarScrollBehavior
import com.xjtu.toolbox.account.AccountActivation
import com.xjtu.toolbox.account.AccountContext
import com.xjtu.toolbox.account.ProfileCustomAvatar
import com.xjtu.toolbox.account.rememberProfileAvatar
import com.xjtu.toolbox.ui.components.decodeAvatarForCrop
import com.xjtu.toolbox.account.applyDetectedAccountType
import com.xjtu.toolbox.hello.HelloProfileStore
import com.xjtu.toolbox.ywtb.YwtbApi
import com.xjtu.toolbox.account.mobileProfileAccount
import com.xjtu.toolbox.account.ProfileTabContent
import com.xjtu.toolbox.nav.AppRoute

// ══════════════════════════════════════════
//  Tab 4 — 我的（含统一登录）
// ══════════════════════════════════════════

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
    // 学工头像在下面的 LaunchedEffect 里于 IO 线程解码，组合时不读盘
    val accountId = loginState.accountId
    val avatarEpoch = AccountContext.switchEpoch
    var schoolPortrait by remember(accountId, avatarEpoch) { mutableStateOf<android.graphics.Bitmap?>(null) }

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
    suspend fun refreshHello(activation: AccountActivation, force: Boolean = false) {
        val profile = HelloProfileStore.ensure(ctx, accountManager, force = force, expected = activation)
            ?: return
        val avatar = withContext(Dispatchers.IO) { HelloProfileStore.cachedDefaultAvatarFor(ctx, activation.accountId) }
        accountManager.withActivation(activation) {
            helloProfile = profile
            schoolPortrait = avatar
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

    LaunchedEffect(accountId, avatarEpoch, isLoggingIn) {
        // 等登录流程交出本次激活，再用新账号这一轮组合的档案和头像状态刷新。
        if (demo != null || isLoggingIn || accountId.isBlank()) return@LaunchedEffect
        accountManager.captureActivation()?.takeIf { it.accountId == accountId }?.let { initial ->
            val avatar = withContext(Dispatchers.IO) { HelloProfileStore.cachedDefaultAvatarFor(ctx, accountId) }
            accountManager.withActivation(initial) { schoolPortrait = avatar }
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

    val avatar = key(accountId, avatarEpoch, demo) {
        val activation = AccountActivation(accountId, avatarEpoch)
        rememberProfileAvatar<android.net.Uri>(
            defaultPortrait = remember(schoolPortrait) { schoolPortrait?.asImageBitmap() },
            isCurrent = {
                demo == null && !DemoOptions.isActive() && accountId.isNotBlank() &&
                    AccountContext.activeAccountId == accountId && AccountContext.switchEpoch == avatarEpoch
            },
            rememberPicker = { picked ->
                val launcher = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri ->
                    if (uri != null) picked(uri)
                }
                val pick: () -> Unit = { launcher.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)) }
                pick
            },
            decode = { uri -> withContext(Dispatchers.IO) { decodeAvatarForCrop(ctx, uri)?.asImageBitmap() } },
            readCustom = {
                withContext(Dispatchers.IO) {
                    if (HelloProfileStore.hasCustomAvatar(ctx, accountId)) {
                        ProfileCustomAvatar(HelloProfileStore.cachedCustomAvatarFor(ctx, accountId)?.asImageBitmap())
                    } else null
                }
            },
            writeCustom = { image ->
                HelloProfileStore.saveCustomAvatarBitmap(ctx, accountId, image.asAndroidBitmap()) { commit ->
                    accountManager.withActivation(activation, commit) == true
                }
            },
            removeCustom = {
                withContext(Dispatchers.IO) {
                    accountManager.withActivation(activation) {
                        HelloProfileStore.clearCustomAvatar(ctx, accountId)
                    } == true
                }
            },
            blocked = { if (demo != null) showBriefMessage(DEMO_UNAVAILABLE) },
        )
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
        account = if (isLoggedIn) mobileProfileAccount(
            activeUsername, displayName, helloProfile, accountCount,
        ).copy(
            avatar = avatar.image,
            avatarVersion = avatar.version,
            downloadSummary = downloadSummary,
        ) else null,
        onNavigate = onNavigate,
        onAvatarClick = avatar.edit,
        onLogout = {
            if (demo == null) scope.launch { accountManager.logoutCurrent() }
            else if (!DemoOptions.exit(ctx)) showBriefMessage("保存失败，请重试")
        },
        scrollBehavior = scrollBehavior,
        contentTopPadding = contentTopPadding,
        extraBottomPadding = extraBottomPadding,
        isLoggingIn = isLoggingIn,
        loginStage = loginStage,
        loginProgress = loginProgress,
        loginError = loginError,
        onLoginErrorChange = { loginError = it },
        onLogin = ::loginAllSystems,
    )
}
