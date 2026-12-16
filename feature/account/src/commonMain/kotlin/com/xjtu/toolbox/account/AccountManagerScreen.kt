package com.xjtu.toolbox.account

import com.xjtu.toolbox.ui.glass.PageScaffold
import com.xjtu.toolbox.ui.components.pageBackgroundColor

import com.xjtu.toolbox.ui.glass.CouiToolbarActionButton
import com.xjtu.toolbox.ui.glass.tabContentBottomPadding
import com.xjtu.toolbox.ui.adaptive.readableWidth
import com.xjtu.toolbox.platform.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Person
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.input.PasswordVisualTransformation
import com.xjtu.toolbox.ui.sensitive
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.foundation.text.KeyboardOptions
import com.xjtu.toolbox.error.FriendlyError
import kotlin.time.Clock
import com.xjtu.toolbox.auth.AccountType
import com.xjtu.toolbox.ui.glass.*
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import top.yukonga.miuix.kmp.basic.Button
import top.yukonga.miuix.kmp.basic.ButtonDefaults
import top.yukonga.miuix.kmp.basic.Card
import top.yukonga.miuix.kmp.basic.CardDefaults
import top.yukonga.miuix.kmp.basic.CircularProgressIndicator
import top.yukonga.miuix.kmp.basic.HorizontalDivider
import top.yukonga.miuix.kmp.basic.Icon
import top.yukonga.miuix.kmp.basic.IconButton
import top.yukonga.miuix.kmp.basic.ProgressIndicatorDefaults
import com.xjtu.toolbox.ui.components.SmallTitle
import com.xjtu.toolbox.ui.components.ArrowPreference
import com.xjtu.toolbox.ui.components.CouiSettingsCard
import top.yukonga.miuix.kmp.basic.Surface
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.basic.TextField
import top.yukonga.miuix.kmp.basic.TextButton
import top.yukonga.miuix.kmp.basic.TooltipBox
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.SwapHoriz
import top.yukonga.miuix.kmp.overlay.OverlayDialog
import top.yukonga.miuix.kmp.theme.MiuixTheme
import top.yukonga.miuix.kmp.utils.overScrollVertical
import com.xjtu.toolbox.util.campusDateTimeOf
import com.xjtu.toolbox.util.formatTwoDigits
import com.xjtu.toolbox.ui.glass.rememberCouiTopAppBarScrollBehavior

/** 由学校网页完成认证的宿主只提供已验证的服务名称和会话操作。 */
class BrowserAccountSession(
    val service: String,
    val signedInServices: List<String>,
    val busy: Boolean,
    val login: () -> Unit,
    val logout: () -> Unit,
    val website: () -> Unit,
    val logoutSummary: String = "将清除所有校园网站的登录状态。",
) {
    val active: Boolean get() = service in signedInServices
}

/** 三个新增入口共用。网页会话只能打开校方认证页，不回退到本地密码表单。 */
internal fun accountLoginAction(
    canAddAccount: Boolean,
    browserSession: BrowserAccountSession?,
    openCredentialDialog: () -> Unit,
): (() -> Unit)? {
    if (!canAddAccount || browserSession?.active == true) return null
    if (browserSession == null) return openCredentialDialog
    return { if (!browserSession.busy) browserSession.login() }
}

/**
 * 多账号管理页。
 *
 * 顶部展示当前账号，列表按「当前账号优先、最近使用优先」排序。
 * 所有账号级操作共享同一 busy 状态，避免切换、删除、新增并发互相踩状态。
 */
@Composable
fun AccountManagerScreen(
    accountManager: AccountsController?,
    /** 当前激活账号（`AccountContext.activeAccountId` 的那个值）。 */
    activeAccountId: String?,
    /** 头像照片那一格。 */
    accountPhoto: AccountPhotoSource? = null,
    canAddAccount: Boolean = true,
    onOpenSettings: (() -> Unit)? = null,
    accountsRevision: Any? = null,
    canManageRealAccounts: Boolean = true,
    notice: String? = null,
    onRetryNotice: (() -> Unit)? = null,
    browserSession: BrowserAccountSession? = null,
    onBack: () -> Unit,
) {
    require((accountManager == null) == (browserSession != null)) { "请选择一种账号管理方式" }
    val scope = rememberCoroutineScope()
    // 登录失败的错误触感，见下面 onSubmit 的 onFailure/catch。
    val haptics = com.xjtu.toolbox.ui.rememberHaptics()
    val activeId = activeAccountId
    fun orderedAccounts(): List<Account> = accountManager?.accountList().orEmpty()
        .sortedWith(
            compareByDescending<Account> { it.accountId == activeId }
                .thenByDescending { it.lastUsedAt }
        )

    var accounts by remember(browserSession != null) { mutableStateOf(orderedAccounts()) }

    // 切换/新增/删除时的 busy 账号 id（避免重复点击）
    var busyAccountId by remember { mutableStateOf<String?>(null) }
    var globalBusy by remember { mutableStateOf(false) }
    var toast by remember { mutableStateOf<String?>(null) }

    // 新增账号弹窗
    var showAddSheet by remember { mutableStateOf(false) }

    // 操作弹窗
    var pendingSwitch by remember { mutableStateOf<Account?>(null) }
    var pendingDelete by remember { mutableStateOf<Account?>(null) }
    var pendingEditPwd by remember { mutableStateOf<Account?>(null) }

    fun refresh() { accounts = orderedAccounts() }

    val scrollBehavior = rememberCouiTopAppBarScrollBehavior()
    val pageBusy = globalBusy || busyAccountId != null || browserSession?.busy == true
    val activeAccount = accounts.firstOrNull { it.accountId == activeId }
    val addAccount = accountLoginAction(canAddAccount, browserSession) {
        if (!pageBusy) showAddSheet = true
    }

    LaunchedEffect(activeId, accountsRevision) {
        refresh()
    }

    // 玻璃顶栏（经典风格下为 null，一切照旧），用法见 ui/glass/GlassTopBar.kt
    PageScaffold(
        title = "账号管理",
        largeTitle = "账号管理",
        navigationIcon = {
            CouiToolbarActionButton(onClick = onBack) {
                Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "返回")
            }
        },
        scrollBehavior = scrollBehavior,
        actions = {
            onOpenSettings?.let { open ->
                CouiToolbarActionButton(onClick = open) {
                    Icon(Icons.Default.Settings, contentDescription = "设置")
                }
            }
            if (addAccount != null) CouiToolbarActionButton(
                onClick = addAccount,
                enabled = !pageBusy,
            ) {
                Icon(Icons.Default.Add, contentDescription = "新增账号")
            }
        },
    ) { page ->
        Column(
            modifier = Modifier
                .readableWidth()
                .fillMaxSize()
                // 采样源必须挂在滚动之前：挂在 verticalScroll 后面录下的是整条跟着滚的长内容，
                // 不是屏幕上这块视口，顶栏按屏幕位置采样就对不上，只剩透明没有模糊

                // 页面是 surface 灰底，卡片（AppCardColor）才看得出边界；用 background 就和白卡同色
                .background(pageBackgroundColor)
                .overScrollVertical()
                .verticalScroll(com.xjtu.toolbox.ui.glass.rememberReportedScrollState(scrollBehavior)).tabContentBottomPadding()

        ) {
            Spacer(Modifier.height(page.top))
            notice?.let { StatusNotice(it, onRetryNotice) }
            ActiveAccountPanel(
                account = activeAccount,
                accountCount = accounts.size,
                busy = pageBusy,
                accountPhoto = accountPhoto,
                onAdd = addAccount,
                browserSession = browserSession,
            )

            if (accounts.isEmpty() && addAccount != null) {
                EmptyAccountsPanel(
                    enabled = !pageBusy,
                    accountPhoto = accountPhoto,
                    onAdd = addAccount,
                    service = browserSession?.service,
                )
            } else if (accounts.isNotEmpty()) {
                SmallTitle("已保存的账号（${accounts.size}）")
                AccountListPanel(
                    accounts = accounts,
                    activeId = activeId,
                    busyAccountId = busyAccountId,
                    enabled = !pageBusy,
                    canManageRealAccounts = canManageRealAccounts,
                    accountPhoto = accountPhoto,
                    onSwitch = { account ->
                        if (account.accountId != activeId && !pageBusy) pendingSwitch = account
                    },
                    onEditPassword = { account ->
                        if (!pageBusy) pendingEditPwd = account
                    },
                    onDelete = { account ->
                        if (!pageBusy) pendingDelete = account
                    },
                )
            }

            if (browserSession != null) {
                var confirmLogout by remember(browserSession.signedInServices) { mutableStateOf(false) }
                val hasSession = browserSession.signedInServices.isNotEmpty()
                CouiSettingsCard {
                    ArrowPreference(
                        title = "打开${browserSession.service}网站",
                        onClick = browserSession.website,
                        enabled = !pageBusy,
                    )
                    // 校方网站可能在验证前就写入 Cookie，取消登录后仍应能手动清理。
                    ArrowPreference(
                        title = if (hasSession) "退出并清除会话" else "清除网页登录状态",
                        summary = if (hasSession) browserSession.signedInServices.joinToString("、", prefix = "一并退出")
                            else "清除本次打开的校园网站会话",
                        onClick = { confirmLogout = true },
                        enabled = !pageBusy,
                    )
                }
                if (confirmLogout) {
                    AccountLogoutDialog(
                        summary = browserSession.logoutSummary,
                        title = if (hasSession) "确认退出" else "清除网页登录状态？",
                        confirmLabel = if (hasSession) "退出登录" else "清除",
                        onDismiss = { confirmLogout = false },
                        onConfirm = { if (!pageBusy) browserSession.logout() },
                    )
                }
                Spacer(Modifier.height(28.dp))
                return@Column
            }
            val controller = checkNotNull(accountManager)
            toast?.let {
                LaunchedEffect(it) {
                    kotlinx.coroutines.delay(1800)
                    toast = null
                }
                StatusNotice(text = it)
            }

            Spacer(Modifier.height(28.dp))

            // ── 四个账号操作弹窗 ──
            //
            // 必须写在 Scaffold 的 content 内：miuix 0.9.3 起 Overlay* 注册进
            // LocalDialogStates，而该 CompositionLocal 只有 Scaffold 提供。
            // 写在 Scaffold 外拿到的是静态默认空列表，无宿主渲染，静默不显示。
    // ── 新增账号弹窗 ──
    if (showAddSheet) {
        AddAccountDialog(
            onDismiss = { showAddSheet = false },
            onSubmit = { user, pwd, type ->
                showAddSheet = false
                globalBusy = true
                scope.launch {
                    try {
                        val result = controller.addAccount(user, pwd, type)
                        result.fold(
                            onSuccess = {
                                refresh()
                                toast = "已添加 ${accountTitle(it)}"
                            },
                            onFailure = {
                                toast = FriendlyError.of(it, "添加账号")
                                haptics.error()
                            },
                        )
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: Exception) {
                        toast = FriendlyError.of(e, "添加账号")
                        haptics.error()
                    } finally {
                        globalBusy = false
                        refresh()
                    }
                }
            }
        )
    }

    // ── 切换确认 ──
    pendingSwitch?.let { target ->
        SwitchConfirmDialog(
            target = target,
            onConfirm = {
                pendingSwitch = null
                busyAccountId = target.accountId
                scope.launch {
                    try {
                        val switched = controller.switchTo(target.accountId)
                        refresh()
                        toast = if (switched != null) {
                            "已切换到 ${accountTitle(switched)}"
                        } else {
                            "账号不存在"
                        }
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: Exception) {
                        toast = FriendlyError.of(e, "切换账号")
                    } finally {
                        busyAccountId = null
                        refresh()
                    }
                }
            },
            onDismiss = { pendingSwitch = null }
        )
    }

    // ── 修改密码弹窗 ──
    pendingEditPwd?.let { target ->
        EditPasswordDialog(
            target = target,
            onDismiss = { pendingEditPwd = null },
            onSubmit = { newPwd ->
                pendingEditPwd = null
                busyAccountId = target.accountId
                scope.launch {
                    try {
                        controller.updatePassword(target.accountId, newPwd)
                        refresh()
                        toast = "已更新 ${target.accountId} 的密码"
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: Exception) {
                        toast = FriendlyError.of(e, "更新密码")
                    } finally {
                        busyAccountId = null
                        refresh()
                    }
                }
            }
        )
    }

    // ── 删除确认 ──
    pendingDelete?.let { target ->
        var deleteCache by remember(target.accountId) { mutableStateOf(true) }
        DeleteConfirmDialog(
            target = target,
            deleteCache = deleteCache,
            onCacheToggle = { deleteCache = it },
            onConfirm = {
                pendingDelete = null
                busyAccountId = target.accountId
                scope.launch {
                    try {
                        val removed = controller.removeAccount(target.accountId, deleteCache)
                        refresh()
                        toast = if (removed) "已删除账号 ${accountTitle(target)}" else "账号不存在"
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: Exception) {
                        toast = FriendlyError.of(e, "删除账号")
                    } finally {
                        busyAccountId = null
                        refresh()
                    }
                }
            },
            onDismiss = { pendingDelete = null }
        )
    }
        }
    }

}

@Composable
private fun ActiveAccountPanel(
    account: Account?,
    accountCount: Int,
    busy: Boolean,
    accountPhoto: AccountPhotoSource?,
    onAdd: (() -> Unit)?,
    browserSession: BrowserAccountSession?,
) {
    Card(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 10.dp),
        cornerRadius = 24.dp,
        colors = CardDefaults.defaultColors(color = com.xjtu.toolbox.ui.components.AppCardColor)
    ) {
        Column(Modifier.fillMaxWidth().padding(18.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                AccountAvatar(
                    account = account,
                    isActive = true,
                    size = 64,
                    textSize = MiuixTheme.textStyles.title1,
                    accountPhoto = accountPhoto
                )
                Spacer(Modifier.width(14.dp))
                Column(Modifier.weight(1f)) {
                    Text(
                        "当前账号",
                        style = MiuixTheme.textStyles.footnote1,
                        color = MiuixTheme.colorScheme.primary,
                        fontWeight = FontWeight.Bold
                    )
                    Spacer(Modifier.height(2.dp))
                    Text(
                        if (browserSession?.active == true) "${browserSession.service}已登录"
                        else account?.let(::accountTitle) ?: "未登录",
                        style = MiuixTheme.textStyles.title1,
                        color = MiuixTheme.colorScheme.onSurface,
                        fontWeight = FontWeight.Bold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    Spacer(Modifier.height(2.dp))
                    Text(
                        when {
                            browserSession == null -> account?.let(::displayAccountId) ?: "添加账号后可在这里快速切换"
                            browserSession.active -> "退出后可更换账号"
                            else -> "在校方网页登录${browserSession.service}"
                        },
                        style = MiuixTheme.textStyles.body2,
                        color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                if (busy) {
                    CircularProgressIndicator(
                        size = 24.dp,
                        strokeWidth = 2.dp,
                        colors = ProgressIndicatorDefaults.progressIndicatorColors()
                    )
                } else if (onAdd != null) {
                    AccountIconAction(
                        icon = Icons.Default.Add,
                        contentDescription = "新增账号",
                        tint = MiuixTheme.colorScheme.primary,
                        enabled = true,
                        onClick = onAdd
                    )
                }
            }
            Spacer(Modifier.height(14.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                AccountInfoChip(
                    if (browserSession == null) "已保存 $accountCount"
                    else "已登录 ${browserSession.signedInServices.size} 个服务",
                    MiuixTheme.colorScheme.primary,
                )
                account?.let {
                    AccountInfoChip(it.accountType.displayName, accountAccent(it, true))
                    AccountInfoChip(lastUsedText(it.lastUsedAt), MiuixTheme.colorScheme.onSurfaceVariantSummary)
                }
            }
        }
    }
}

@Composable
private fun EmptyAccountsPanel(
    enabled: Boolean,
    accountPhoto: AccountPhotoSource?,
    onAdd: () -> Unit,
    service: String?,
) {
    Card(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 8.dp),
        cornerRadius = 20.dp,
        colors = CardDefaults.defaultColors(color = com.xjtu.toolbox.ui.components.AppCardColor)
    ) {
        Column(
            Modifier.fillMaxWidth().padding(22.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            AccountAvatar(
                account = null,
                isActive = false,
                size = 56,
                textSize = MiuixTheme.textStyles.title2,
                accountPhoto = accountPhoto,
            )
            Spacer(Modifier.height(12.dp))
            Text(
                if (service == null) "还没有保存账号" else "${service}尚未登录",
                style = MiuixTheme.textStyles.subtitle,
                color = MiuixTheme.colorScheme.onSurface,
                fontWeight = FontWeight.Bold
            )
            Spacer(Modifier.height(4.dp))
            Text(
                if (service == null) "登录统一身份认证，课表、成绩、校园卡自动同步"
                else "请在学校页面完成认证，应用不保存密码",
                style = MiuixTheme.textStyles.footnote1,
                color = MiuixTheme.colorScheme.onSurfaceVariantSummary
            )
            Spacer(Modifier.height(14.dp))
            Button(onClick = onAdd, enabled = enabled, colors = ButtonDefaults.buttonColorsPrimary()) { Text("添加账号", color = MiuixTheme.colorScheme.onPrimary) }
        }
    }
}

@Composable
private fun AccountListPanel(
    accounts: List<Account>,
    activeId: String?,
    busyAccountId: String?,
    enabled: Boolean,
    canManageRealAccounts: Boolean,
    onSwitch: (Account) -> Unit,
    onEditPassword: (Account) -> Unit,
    accountPhoto: AccountPhotoSource?,
    onDelete: (Account) -> Unit,
) {
    Card(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 4.dp),
        cornerRadius = 20.dp,
        colors = CardDefaults.defaultColors(color = com.xjtu.toolbox.ui.components.AppCardColor),
    ) {
        Column {
            accounts.forEachIndexed { index, account ->
                AccountRow(
                    account = account,
                    isActive = account.accountId == activeId,
                    busy = busyAccountId == account.accountId,
                    enabled = enabled,
                    onSwitch = { onSwitch(account) },
                    canManage = account.isDemoAccount || canManageRealAccounts,
                    onEditPassword = { onEditPassword(account) },
                    accountPhoto = accountPhoto,
                    onDelete = { onDelete(account) }
                )
                if (index != accounts.lastIndex) {
                    HorizontalDivider(
                        modifier = Modifier.padding(start = 86.dp),
                        color = MiuixTheme.colorScheme.onSurface.copy(alpha = 0.08f)
                    )
                }
            }
        }
    }
}

@Composable
private fun AccountRow(
    account: Account,
    isActive: Boolean,
    busy: Boolean,
    enabled: Boolean,
    canManage: Boolean,
    onSwitch: () -> Unit,
    onEditPassword: () -> Unit,
    accountPhoto: AccountPhotoSource?,
    onDelete: () -> Unit,
) {
    val rowEnabled = enabled && !busy
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 82.dp)
            .clickable(enabled = rowEnabled && !isActive) { onSwitch() }
            .padding(horizontal = 16.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        AccountAvatar(
            account = account,
            isActive = isActive,
            size = 50,
            textSize = MiuixTheme.textStyles.title3,
            accountPhoto = accountPhoto
        )
        Spacer(Modifier.width(14.dp))
        Column(Modifier.weight(1f)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    accountTitle(account),
                    style = MiuixTheme.textStyles.subtitle,
                    fontWeight = FontWeight.Bold,
                    color = MiuixTheme.colorScheme.onSurface,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f)
                )
                if (account.isDemoAccount) {
                    Spacer(Modifier.width(8.dp))
                    AccountInfoChip("演示", com.xjtu.toolbox.ui.theme.SemanticColors.current.warning.foreground)
                }
                if (isActive) {
                    Spacer(Modifier.width(8.dp))
                    AccountInfoChip("当前", MiuixTheme.colorScheme.primary)
                }
            }
            Spacer(Modifier.height(2.dp))
            Text(
                displayAccountId(account),
                style = MiuixTheme.textStyles.body2,
                color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            Spacer(Modifier.height(3.dp))
            Text(
                "${account.accountType.displayName} · ${lastUsedText(account.lastUsedAt)}",
                style = MiuixTheme.textStyles.footnote2,
                color = MiuixTheme.colorScheme.onSurfaceVariantSummary.copy(alpha = 0.72f),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
        Spacer(Modifier.width(10.dp))
        if (busy) {
            CircularProgressIndicator(
                size = 24.dp,
                strokeWidth = 2.dp,
                colors = ProgressIndicatorDefaults.progressIndicatorColors()
            )
        } else {
            Row(
                horizontalArrangement = Arrangement.spacedBy(2.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                if (!isActive) {
                    AccountIconAction(
                        icon = Icons.Default.SwapHoriz,
                        contentDescription = "切换账号",
                        tint = MiuixTheme.colorScheme.primary,
                        enabled = rowEnabled,
                        onClick = onSwitch
                    )
                }
                if (canManage && !account.isDemoAccount) AccountIconAction(
                    icon = Icons.Default.Edit,
                    contentDescription = "修改密码",
                    tint = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                    enabled = rowEnabled,
                    onClick = onEditPassword
                )
                if (canManage) AccountIconAction(
                    icon = Icons.Default.Delete,
                    contentDescription = "删除账号",
                    tint = MiuixTheme.colorScheme.error,
                    enabled = rowEnabled,
                    onClick = onDelete
                )
            }
        }
    }
}

@Composable
private fun AccountAvatar(
    account: Account?,
    isActive: Boolean,
    size: Int,
    textSize: androidx.compose.ui.text.TextStyle,
    accountPhoto: AccountPhotoSource?,
) {
    val accent = account?.let { accountAccent(it, isActive) } ?: MiuixTheme.colorScheme.primary
    val gradient = Brush.verticalGradient(
        colors = if (isActive) {
            listOf(MiuixTheme.colorScheme.primary, MiuixTheme.colorScheme.primaryVariant)
        } else {
            listOf(accent.copy(alpha = 0.22f), accent.copy(alpha = 0.10f))
        }
    )
    val label = account?.let { accountTitle(it).take(1).uppercase() }

    // 证件照走宿主缝 [AccountPhotoSource]；没有就落到首字母/图标那一档。
    val photo = if (accountPhoto != null && account != null && !account.isDemoAccount) accountPhoto.photo(account.accountId) else null

    Box(
        modifier = Modifier
            .size(size.dp)
            .clip(CircleShape)
            .background(gradient),
        contentAlignment = Alignment.Center
    ) {
        when {
            photo != null -> androidx.compose.foundation.Image(
                bitmap = photo,
                contentDescription = null,
                modifier = Modifier.fillMaxSize(),
                contentScale = androidx.compose.ui.layout.ContentScale.Crop
            )
            label == null -> Icon(
                Icons.Default.Person,
                contentDescription = null,
                tint = if (isActive) MiuixTheme.colorScheme.onPrimary else accent,
                modifier = Modifier.size((size * 0.46f).dp)
            )
            else -> Text(
                label,
                color = if (isActive) MiuixTheme.colorScheme.onPrimary else accent,
                style = textSize,
                fontWeight = FontWeight.Bold
            )
        }
    }
}

@Composable
private fun AccountInfoChip(text: String, color: Color) {
    Surface(
        shape = RoundedCornerShape(50.dp),
        color = color.copy(alpha = 0.10f)
    ) {
        Text(
            text,
            modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp),
            style = MiuixTheme.textStyles.footnote2,
            color = color,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
    }
}

@Composable
private fun AccountIconAction(
    icon: ImageVector,
    contentDescription: String,
    tint: Color,
    enabled: Boolean,
    onClick: () -> Unit,
) {
    val iconColor = if (enabled) tint else MiuixTheme.colorScheme.onSurfaceVariantSummary.copy(alpha = 0.42f)
    TooltipBox(
        text = contentDescription,
        enabled = enabled
    ) {
        Box(
            modifier = Modifier
                .size(40.dp)
                .clip(CircleShape)
                .background(iconColor.copy(alpha = if (enabled) 0.10f else 0.05f))
                .clickable(enabled = enabled, onClick = onClick),
            contentAlignment = Alignment.Center
        ) {
            Icon(icon, contentDescription = contentDescription, tint = iconColor, modifier = Modifier.size(20.dp))
        }
    }
}

@Composable
private fun StatusNotice(text: String, onRetry: (() -> Unit)? = null) {
    Card(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 10.dp),
        cornerRadius = 16.dp,
        colors = CardDefaults.defaultColors(color = MiuixTheme.colorScheme.primary.copy(alpha = 0.10f))
    ) {
        Text(
            text,
            modifier = Modifier.padding(horizontal = 16.dp, vertical = 12.dp),
            style = MiuixTheme.textStyles.footnote1,
            color = MiuixTheme.colorScheme.primary,
            fontWeight = FontWeight.Bold
        )
        onRetry?.let { TextButton(text = "重试", onClick = it, modifier = Modifier.padding(horizontal = 16.dp)) }
    }
}

@Composable
private fun AddAccountDialog(
    onDismiss: () -> Unit,
    onSubmit: (username: String, password: String, accountType: AccountType) -> Unit,
    // 身份不再让用户选：登录后由一网通办返回的 identityTypeName 自动判定
    // （见 AccountType.fromIdentityName）。这里先按本科生占位，登录成功即被校正。
) {
    var username by remember { mutableStateOf("") }
    var password by remember { mutableStateOf("") }
    var pwdVisible by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    // PR T：表单校验失败（学号/密码留空）的错误触感。
    val haptics = com.xjtu.toolbox.ui.rememberHaptics()

    BackHandler { onDismiss() }
    OverlayDialog(
        show = true,
        title = "添加账号",
        onDismissRequest = onDismiss
    ) {
        Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            TextField(
                value = username, onValueChange = { username = it; error = null },
                label = "学号 / 手机号", singleLine = true,
                modifier = Modifier.fillMaxWidth(),
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Text)
            )
            TextField(
                value = password, onValueChange = { password = it; error = null },
                label = "密码", singleLine = true,
                modifier = Modifier.fillMaxWidth().sensitive(),
                visualTransformation = if (pwdVisible) VisualTransformation.None else PasswordVisualTransformation(),
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
                trailingIcon = {
                    IconButton(onClick = { pwdVisible = !pwdVisible }, modifier = Modifier.padding(end = 8.dp)) {
                        Icon(
                            if (pwdVisible) Icons.Default.Check else Icons.Default.Edit,
                            contentDescription = if (pwdVisible) "隐藏密码" else "显示密码"
                        )
                    }
                }
            )
            error?.let {
                Text(it, color = MiuixTheme.colorScheme.error, style = MiuixTheme.textStyles.footnote1)
            }
            Row(Modifier.fillMaxWidth()) {
                TextButton(text = "取消", onClick = onDismiss, modifier = Modifier.weight(1f))
                Spacer(Modifier.width(20.dp))
                TextButton(
                    text = "登录并添加",
                    onClick = {
                        if (username.isBlank() || password.isBlank()) {
                            error = "请输入学号和密码"
                            haptics.error()
                            return@TextButton
                        }
                        onSubmit(username.trim(), password, AccountType.UNDERGRADUATE)
                    },
                    modifier = Modifier.weight(1f),
                    colors = ButtonDefaults.textButtonColorsPrimary()
                )
            }
        }
    }
}

@Composable
private fun SwitchConfirmDialog(
    target: Account,
    onConfirm: () -> Unit,
    onDismiss: () -> Unit,
) {
    BackHandler { onDismiss() }
    OverlayDialog(
        show = true,
        title = "切换账号",
        summary = "切换到 ${target.nickname ?: target.accountId}，当前账号的数据会保留",
        onDismissRequest = onDismiss
    ) {
        Row(Modifier.fillMaxWidth()) {
            TextButton(text = "取消", onClick = onDismiss, modifier = Modifier.weight(1f))
            Spacer(Modifier.width(20.dp))
            TextButton(
                text = "切换",
                onClick = onConfirm,
                modifier = Modifier.weight(1f),
                colors = ButtonDefaults.textButtonColorsPrimary()
            )
        }
    }
}

@Composable
private fun EditPasswordDialog(
    target: Account,
    onDismiss: () -> Unit,
    onSubmit: (String) -> Unit,
) {
    var pwd by remember { mutableStateOf("") }
    var visible by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    BackHandler { onDismiss() }
    OverlayDialog(
        show = true,
        title = "修改密码",
        summary = "${target.accountId} 之后用新密码登录。",
        onDismissRequest = onDismiss
    ) {
        Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            TextField(
                value = pwd, onValueChange = { pwd = it; error = null },
                label = "新密码", singleLine = true,
                modifier = Modifier.fillMaxWidth().sensitive(),
                visualTransformation = if (visible) VisualTransformation.None else PasswordVisualTransformation(),
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
                trailingIcon = {
                    IconButton(onClick = { visible = !visible }, modifier = Modifier.padding(end = 8.dp)) {
                        Icon(
                            if (visible) Icons.Default.Check else Icons.Default.Edit,
                            contentDescription = if (visible) "隐藏密码" else "显示密码",
                        )
                    }
                }
            )
            error?.let { Text(it, color = MiuixTheme.colorScheme.error, style = MiuixTheme.textStyles.footnote1) }
            Row(Modifier.fillMaxWidth()) {
                TextButton(text = "取消", onClick = onDismiss, modifier = Modifier.weight(1f))
                Spacer(Modifier.width(20.dp))
                TextButton(
                    text = "保存",
                    onClick = {
                        if (pwd.isBlank()) { error = "密码不能为空"; return@TextButton }
                        onSubmit(pwd)
                    },
                    modifier = Modifier.weight(1f),
                    colors = ButtonDefaults.textButtonColorsPrimary()
                )
            }
        }
    }
}

@Composable
private fun DeleteConfirmDialog(
    target: Account,
    deleteCache: Boolean,
    onCacheToggle: (Boolean) -> Unit,
    onConfirm: () -> Unit,
    onDismiss: () -> Unit,
) {
    BackHandler { onDismiss() }
    OverlayDialog(
        show = true,
        title = "删除账号",
        summary = if (target.isDemoAccount) "将从本机移除小岱。" else "将从本机移除 ${target.accountId} 的账号和登录信息。" +
            if (deleteCache) "同时清除该账号的课表、成绩等缓存数据。" else "保留其本地缓存。",
        onDismissRequest = onDismiss
    ) {
        Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            if (!target.isDemoAccount) Row(
                Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(10.dp))
                    .clickable { onCacheToggle(!deleteCache) }
                    .padding(vertical = 4.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Surface(
                    modifier = Modifier.size(24.dp), shape = CircleShape,
                    color = if (deleteCache) MiuixTheme.colorScheme.primary else MiuixTheme.colorScheme.surfaceVariant
                ) {
                    if (deleteCache) {
                        Box(contentAlignment = Alignment.Center) {
                            Icon(Icons.Default.Check, null, Modifier.size(14.dp), tint = MiuixTheme.colorScheme.onPrimary)
                        }
                    }
                }
                Spacer(Modifier.width(10.dp))
                Text("同时删除本地缓存", style = MiuixTheme.textStyles.body2)
            }
            Row(Modifier.fillMaxWidth()) {
                TextButton(text = "取消", onClick = onDismiss, modifier = Modifier.weight(1f))
                Spacer(Modifier.width(20.dp))
                TextButton(
                    text = "删除",
                    onClick = onConfirm,
                    modifier = Modifier.weight(1f),
                    colors = com.xjtu.toolbox.ui.components.appDangerTextButtonColors(),
                )
            }
        }
    }
}

private fun displayAccountId(account: Account): String =
    if (account.isDemoAccount) DEMO_STUDENT_ID else account.accountId

private fun accountTitle(account: Account): String =
    account.nickname?.takeIf { it.isNotBlank() } ?: account.accountId

@Composable
private fun accountAccent(account: Account, isActive: Boolean): Color {
    // 当前账号跟主题色；其余账号按账号号轮一个固定色，好区分
    if (isActive) return MiuixTheme.colorScheme.primary
    val palette = listOf(
        Color(0xFF0A84FF),
        Color(0xFF34C759),
        Color(0xFFFF9F0A),
        Color(0xFFFF375F),
        Color(0xFF5E5CE6),
        Color(0xFF00A7A7),
    )
    val index = (account.accountId.hashCode() and Int.MAX_VALUE) % palette.size
    return palette[index]
}

private fun lastUsedText(ts: Long): String {
    if (ts <= 0L) return "未使用"
    // `System.currentTimeMillis()` → `kotlin.time.Clock`（这一屏现在在 `:core` 的 commonMain，
    // 三个目标都要编：JVM 的墙上时钟写法在 wasm 上不存在；与 `calendar`/`inbox` 那几屏同一条口径）。
    val delta = Clock.System.now().toEpochMilliseconds() - ts
    val min = delta / 60_000L
    return when {
        min < 1 -> "刚刚"
        min < 60 -> "${min} 分钟前"
        min < 60 * 24 -> "${min / 60} 小时前"
        min < 60 * 24 * 30 -> "${min / (60 * 24)} 天前"
        // 超过一个月只显示月-日。手写而不是 `SimpleDateFormat`：那是 java.text（JVM/Android 专属），
        // 与 `score/formatTwoDecimals` / `CourseColors.toHex` 同一条「不引 java.* 到 commonMain」的口径。
        else -> monthDayText(ts)
    }
}

/** 时间戳→ `MM-dd`。 */
private fun monthDayText(ts: Long): String {
    val date = campusDateTimeOf(ts).date
    return "${formatTwoDigits(date.monthNumber)}-${formatTwoDigits(date.dayOfMonth)}"
}
