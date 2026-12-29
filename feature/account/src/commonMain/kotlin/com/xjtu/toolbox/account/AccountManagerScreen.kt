package com.xjtu.toolbox.account

import io.github.dzhz.ui.overlay.DialogButtons
import io.github.dzhz.ui.lists.ListRow
import io.github.dzhz.ui.controls.HoverTip
import io.github.dzhz.ui.theme.strong
import io.github.dzhz.ui.theme.DzhzTheme
import io.github.dzhz.ui.theme.LocalContentColor
import io.github.dzhz.ui.controls.Icon
import io.github.dzhz.ui.controls.Text
import io.github.dzhz.ui.feedback.NoticeTone
import io.github.dzhz.ui.feedback.NoticeBar
import io.github.dzhz.ui.controls.ChoiceTile
import io.github.dzhz.ui.controls.Avatar
import androidx.compose.ui.graphics.takeOrElse
import io.github.dzhz.ui.controls.Tag
import io.github.dzhz.ui.lists.SectionDivider
import io.github.dzhz.ui.feedback.LoadingArc
import io.github.dzhz.ui.controls.AppIconButton
import io.github.dzhz.ui.surface.SolidCard
import io.github.dzhz.ui.glass.rememberReportedScrollState
import io.github.dzhz.ui.controls.PillButton
import io.github.dzhz.ui.controls.TextLinkDefaults
import io.github.dzhz.ui.controls.TextLink
import io.github.dzhz.ui.glass.PageScaffold
import io.github.dzhz.ui.background.pageBackgroundColor

import io.github.dzhz.ui.glass.GlassToolbarActionButton
import io.github.dzhz.ui.glass.tabContentBottomPadding
import io.github.dzhz.ui.adaptive.readableWidth
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.input.PasswordVisualTransformation
import io.github.dzhz.ui.platform.sensitive
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.foundation.text.KeyboardOptions
import com.xjtu.toolbox.account.l10n.AccountStrings
import com.xjtu.toolbox.account.l10n.AccountStringsTable
import com.xjtu.toolbox.error.FriendlyError
import com.xjtu.toolbox.l10n.L10nFormat
import com.xjtu.toolbox.l10n.UiText
import com.xjtu.toolbox.ui.l10n.CommonStrings
import kotlin.time.Clock
import com.xjtu.toolbox.auth.AccountType
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import io.github.dzhz.ui.lists.SmallTitle
import io.github.dzhz.ui.fields.TextField
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.SwapHoriz
import io.github.dzhz.ui.overlay.RoundDialog
import io.github.dzhz.ui.feedback.overScrollVertical
import com.xjtu.toolbox.util.campusDateTimeOf
import io.github.dzhz.ui.glass.rememberGlassTopAppBarScrollBehavior
import com.xjtu.toolbox.ui.components.BuildNotice
import com.xjtu.toolbox.ui.components.LocalBuildNotices

/** Both mobile hosts use the same account actions. Demo entries stay separate from real accounts. */
@Composable
fun MobileAccountManagerScreen(
    accountManager: AccountsController,
    activeAccountId: String?,
    accountsRevision: Any?,
    accountPhoto: AccountPhotoSource,
    hasCredentials: Boolean,
    onOpenSettings: () -> Unit,
    onBack: () -> Unit,
    demo: Boolean = false,
    storageReady: Boolean = true,
    notice: String? = null,
    onRetryNotice: (() -> Unit)? = null,
) {
    val allowChanges = storageReady && !demo
    AccountManagerScreen(
        accountManager = accountManager,
        activeAccountId = if (demo) DEMO_ACCOUNT_ID else activeAccountId,
        accountsRevision = accountsRevision,
        accountPhoto = accountPhoto.takeIf { allowChanges },
        canAddAccount = allowChanges,
        canManageRealAccounts = allowChanges,
        onOpenSettings = if (hasCredentials) null else onOpenSettings,
        notice = notice, onRetryNotice = onRetryNotice, onBack = onBack,
    )
}

/**
 * 多账号管理页。
 *
 * 顶部展示当前账号，列表按「当前账号优先、最近使用优先」排序。
 * 所有账号级操作共享同一 busy 状态，避免切换、删除、新增并发互相踩状态。
 */
@Composable
fun AccountManagerScreen(
    accountManager: AccountsController,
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
    onBack: () -> Unit,
) {
    val strings = AccountStrings.current
    val commonStrings = CommonStrings.current
    val scope = rememberCoroutineScope()
    // 登录失败的错误触感，见下面 onSubmit 的 onFailure/catch。
    val haptics = io.github.dzhz.ui.rememberHaptics()
    val activeId = activeAccountId
    fun orderedAccounts(): List<Account> = accountManager.accountList()
        .sortedWith(
            compareByDescending<Account> { it.accountId == activeId }
                .thenByDescending { it.lastUsedAt }
        )

    var accounts by remember { mutableStateOf(orderedAccounts()) }

    // 切换/新增/删除时的 busy 账号 id（避免重复点击）
    var busyAccountId by remember { mutableStateOf<String?>(null) }
    var globalBusy by remember { mutableStateOf(false) }
    var toastText by remember { mutableStateOf<UiText?>(null) }

    // 新增账号弹窗
    var showAddSheet by remember { mutableStateOf(false) }

    // 操作弹窗
    var pendingSwitch by remember { mutableStateOf<Account?>(null) }
    var pendingDelete by remember { mutableStateOf<Account?>(null) }
    var pendingEditPwd by remember { mutableStateOf<Account?>(null) }

    fun refresh() { accounts = orderedAccounts() }

    val scrollBehavior = rememberGlassTopAppBarScrollBehavior()
    val pageBusy = globalBusy || busyAccountId != null
    val activeAccount = accounts.firstOrNull { it.accountId == activeId }

    LaunchedEffect(activeId, accountsRevision) {
        refresh()
    }

    // 玻璃顶栏（经典风格下为 null，一切照旧），用法见 ui/glass/GlassTopBar.kt
    PageScaffold(
        title = strings.title,
        largeTitle = strings.title,
        navigationIcon = {
            GlassToolbarActionButton(onClick = onBack) {
                Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = commonStrings.back)
            }
        },
        scrollBehavior = scrollBehavior,
        actions = {
            onOpenSettings?.let { open ->
                GlassToolbarActionButton(onClick = open) {
                    Icon(Icons.Default.Settings, contentDescription = commonStrings.settings)
                }
            }
            if (canAddAccount) GlassToolbarActionButton(
                onClick = { showAddSheet = true },
                enabled = !pageBusy,
            ) {
                Icon(Icons.Default.Add, contentDescription = strings.actionAddAccountDesc)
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
                .verticalScroll(io.github.dzhz.ui.glass.rememberReportedScrollState(scrollBehavior)).tabContentBottomPadding()

        ) {
            Spacer(Modifier.height(page.top))
            notice?.let { StatusNotice(it, onRetryNotice) }
            ActiveAccountPanel(
                account = activeAccount,
                accountCount = accounts.size,
                busy = pageBusy,
                accountPhoto = accountPhoto,
                onAdd = if (canAddAccount) { { if (!pageBusy) showAddSheet = true } } else null
            )

            if (accounts.isEmpty() && canAddAccount) {
                EmptyAccountsPanel(
                    enabled = !pageBusy,
                    accountPhoto = accountPhoto,
                    onAdd = { showAddSheet = true }
                )
            } else if (accounts.isNotEmpty()) {
                SmallTitle(strings.savedAccountsHeader(accounts.size))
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

            toastText?.let { currentToast ->
                LaunchedEffect(currentToast) {
                    kotlinx.coroutines.delay(1800)
                    toastText = null
                }
                StatusNotice(text = currentToast.resolve())
            }

            Spacer(Modifier.height(28.dp))

    if (showAddSheet) {
        AddAccountDialog(
            onDismiss = { showAddSheet = false },
            onSubmit = { user, pwd, type ->
                showAddSheet = false
                globalBusy = true
                scope.launch {
                    try {
                        val result = accountManager.addAccount(user, pwd, type)
                        result.fold(
                            onSuccess = {
                                refresh()
                                toastText = UiText.dynamic { lang ->
                                    val s = AccountStrings.of(lang)
                                    s.toastAccountAdded(accountTitle(it, s))
                                }
                            },
                            onFailure = {
                                toastText = FriendlyError.uiText(it) { lang -> AccountStrings.of(lang).actionAddAccount }
                                haptics.error()
                            },
                        )
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: Exception) {
                        toastText = FriendlyError.uiText(e) { lang -> AccountStrings.of(lang).actionAddAccount }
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
                        val switched = accountManager.switchTo(target.accountId)
                        refresh()
                        toastText = if (switched != null) {
                            UiText.dynamic { lang ->
                                val s = AccountStrings.of(lang)
                                s.toastAccountSwitched(accountTitle(switched, s))
                            }
                        } else {
                            UiText.dynamic { lang -> AccountStrings.of(lang).toastAccountNotFound }
                        }
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: Exception) {
                        toastText = FriendlyError.uiText(e) { lang -> AccountStrings.of(lang).actionSwitchAccountOp }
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
                        accountManager.updatePassword(target.accountId, newPwd)
                        refresh()
                        toastText = UiText.dynamic { lang -> AccountStrings.of(lang).toastPasswordUpdated(target.accountId) }
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: Exception) {
                        toastText = FriendlyError.uiText(e) { lang -> AccountStrings.of(lang).actionUpdatePassword }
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
                        val removed = accountManager.removeAccount(target.accountId, deleteCache)
                        refresh()
                        toastText = if (removed) {
                            UiText.dynamic { lang ->
                                val s = AccountStrings.of(lang)
                                s.toastAccountDeleted(accountTitle(target, s))
                            }
                        } else {
                            UiText.dynamic { lang -> AccountStrings.of(lang).toastAccountNotFound }
                        }
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: Exception) {
                        toastText = FriendlyError.uiText(e) { lang -> AccountStrings.of(lang).actionDeleteAccountOp }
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
) {
    val strings = AccountStrings.current
    SolidCard(modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 10.dp)) {
        Column(Modifier.fillMaxWidth().padding(18.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                AccountAvatar(
                    account = account,
                    isActive = true,
                    size = 64,
                    accountPhoto = accountPhoto
                )
                Spacer(Modifier.width(14.dp))
                Column(Modifier.weight(1f)) {
                    Text(
                        strings.currentAccountLabel,
                        style = DzhzTheme.type.note,
                        color = DzhzTheme.colors.accent,
                        fontWeight = FontWeight.Bold
                    )
                    Spacer(Modifier.height(2.dp))
                    Text(
                        account?.let { accountTitle(it, strings) } ?: strings.notLoggedIn,
                        style = DzhzTheme.type.large,
                        color = DzhzTheme.colors.ink,
                        fontWeight = FontWeight.Bold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    Spacer(Modifier.height(2.dp))
                    Text(
                        account?.let(::displayAccountId) ?: strings.addAccountHint,
                        style = DzhzTheme.type.small,
                        color = DzhzTheme.colors.muted,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                if (busy) {
                    LoadingArc(size = 24.dp, strokeWidth = 2.dp)
                } else if (onAdd != null) {
                    AccountIconAction(
                        icon = Icons.Default.Add,
                        contentDescription = strings.actionAddAccountDesc,
                        tint = DzhzTheme.colors.accent,
                        enabled = true,
                        onClick = onAdd
                    )
                }
            }
            Spacer(Modifier.height(14.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Tag(strings.savedCountTag(accountCount))
                account?.let {
                    Tag(it.accountType.localizedName(strings))
                    Tag(lastUsedText(it.lastUsedAt, strings))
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
) {
    val strings = AccountStrings.current
    SolidCard(modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 8.dp)) {
        Column(
            Modifier.fillMaxWidth().padding(22.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            AccountAvatar(
                account = null,
                isActive = false,
                size = 56,
                accountPhoto = accountPhoto,
            )
            Spacer(Modifier.height(12.dp))
            Text(
                strings.emptyTitle,
                style = DzhzTheme.type.small.strong,
                color = DzhzTheme.colors.ink,
                fontWeight = FontWeight.Bold
            )
            Spacer(Modifier.height(4.dp))
            Text(
                strings.emptySubtitle,
                style = DzhzTheme.type.note,
                color = DzhzTheme.colors.muted
            )
            Spacer(Modifier.height(14.dp))
            PillButton(strings.emptyAddButton, onClick = onAdd, enabled = enabled, primary = true)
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
    SolidCard(modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 4.dp)) {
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
                    SectionDivider(86.dp, 0.dp)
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
    val strings = AccountStrings.current
    val rowEnabled = enabled && !busy
    ListRow(
        accountTitle(account, strings), note = displayAccountId(account), titleLines = 1, noteLines = 1,
        leading = { AccountAvatar(account = account, isActive = isActive, size = 50, accountPhoto = accountPhoto) },
        below = {
            Text(
                "${account.accountType.localizedName(strings)} · ${lastUsedText(account.lastUsedAt, strings)}",
                style = DzhzTheme.type.note, color = DzhzTheme.colors.muted, maxLines = 1, overflow = TextOverflow.Ellipsis,
            )
        },
        trailing = {
            if (account.isDemoAccount) Tag(strings.tagDemo)
            if (isActive) Tag(strings.tagCurrent, color = DzhzTheme.colors.accent)
            if (busy) LoadingArc(size = 24.dp, strokeWidth = 2.dp)
            else Row(horizontalArrangement = Arrangement.spacedBy(2.dp), verticalAlignment = Alignment.CenterVertically) {
                if (!isActive) AccountIconAction(Icons.Default.SwapHoriz, strings.actionSwitchAccount, tint = DzhzTheme.colors.accent, enabled = rowEnabled, onClick = onSwitch)
                if (canManage && !account.isDemoAccount) AccountIconAction(Icons.Default.Edit, strings.actionEditPassword, enabled = rowEnabled, onClick = onEditPassword)
                if (canManage) AccountIconAction(Icons.Default.Delete, strings.actionDeleteAccount, danger = true, enabled = rowEnabled, onClick = onDelete)
            }
        },
        onClickLabel = strings.switchToThisAccount,
        // 正在用的、正在切换的点不动，样子不变
        onClick = if (rowEnabled && !isActive) onSwitch else null,
    )
}

@Composable
private fun AccountAvatar(
    account: Account?,
    isActive: Boolean,
    size: Int,
    accountPhoto: AccountPhotoSource?,
) {
    val strings = AccountStrings.current
    // 证件照走宿主缝 [AccountPhotoSource]；没有就落到字或图标那一档。
    val photo = if (accountPhoto != null && account != null && !account.isDemoAccount) accountPhoto.photo(account.accountId) else null
    Avatar(
        name = account?.let { accountTitle(it, strings) }.orEmpty(),
        size = size.dp,
        color = account?.let { accountAccent(it, isActive) } ?: DzhzTheme.colors.accent,
        loaded = account == null || photo != null,
    ) {
        if (account == null) Icon(Icons.Default.Person, contentDescription = null, tint = Color.White, modifier = Modifier.size((size * 0.46f).dp))
        else if (photo != null) androidx.compose.foundation.Image(
            bitmap = photo,
            contentDescription = null,
            modifier = Modifier.fillMaxSize(),
            contentScale = androidx.compose.ui.layout.ContentScale.Crop,
        )
    }
}

@Composable
private fun AccountIconAction(
    icon: ImageVector,
    contentDescription: String,
    enabled: Boolean,
    onClick: () -> Unit,
    /** 不给就用图标按钮自己的灰（删除按下才变红）。 */
    tint: Color = Color.Unspecified,
    danger: Boolean = false,
) {
    HoverTip(contentDescription, enabled = enabled) {
        AppIconButton(onClick, enabled = enabled, danger = danger) {
            Icon(icon, contentDescription = contentDescription, tint = tint.takeOrElse { LocalContentColor.current }, modifier = Modifier.size(20.dp))
        }
    }
}

@Composable
internal fun StatusNotice(text: String, onRetry: (() -> Unit)? = null) {
    val commonStrings = CommonStrings.current
    NoticeBar(
        text,
        Modifier.padding(horizontal = 16.dp, vertical = 10.dp),
        tone = NoticeTone.Info,
        trailing = onRetry?.let { retry -> { TextLink(commonStrings.retry, retry, contentPadding = TextLinkDefaults.TouchPadding) } },
    )
}

@Composable
private fun AddAccountDialog(
    onDismiss: () -> Unit,
    onSubmit: (username: String, password: String, accountType: AccountType) -> Unit,
    // 身份不再让用户选：登录后由一网通办返回的 identityTypeName 自动判定
    // （见 AccountType.fromIdentityName）。这里先按本科生占位，登录成功即被校正。
) {
    val strings = AccountStrings.current
    val commonStrings = CommonStrings.current
    var username by remember { mutableStateOf("") }
    var password by remember { mutableStateOf("") }
    var pwdVisible by remember { mutableStateOf(false) }
    var missingError by remember { mutableStateOf(false) }
    // PR T：表单校验失败（学号/密码留空）的错误触感。
    val haptics = io.github.dzhz.ui.rememberHaptics()

    RoundDialog(
        show = true,
        title = strings.dialogAddTitle,
        onDismissRequest = onDismiss
    ) {
        Column(
            Modifier.fillMaxWidth().verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            BuildNotice(LocalBuildNotices.current.login)
            TextField(
                value = username, onValueChange = { username = it; missingError = false },
                label = strings.fieldUsernameLabel, singleLine = true,
                modifier = Modifier.fillMaxWidth(),
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Text)
            )
            TextField(
                value = password, onValueChange = { password = it; missingError = false },
                label = strings.fieldPasswordLabel, singleLine = true,
                modifier = Modifier.fillMaxWidth().sensitive(),
                visualTransformation = if (pwdVisible) VisualTransformation.None else PasswordVisualTransformation(),
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
                trailingIcon = {
                    AppIconButton(onClick = { pwdVisible = !pwdVisible }, modifier = Modifier.padding(end = 8.dp)) {
                        Icon(
                            if (pwdVisible) Icons.Default.Check else Icons.Default.Edit,
                            contentDescription = if (pwdVisible) strings.hidePassword else strings.showPassword
                        )
                    }
                }
            )
            if (missingError) {
                Text(strings.errorMissingCredentials, color = DzhzTheme.colors.danger, style = DzhzTheme.type.note)
            }
            DialogButtons(
                strings.dialogAddConfirm,
                {
                    if (username.isBlank() || password.isBlank()) {
                        missingError = true
                        haptics.error()
                        return@DialogButtons
                    }
                    onSubmit(username.trim(), password, AccountType.UNDERGRADUATE)
                },
                cancel = commonStrings.cancel,
                onCancel = onDismiss,
            )
        }
    }
}

@Composable
private fun SwitchConfirmDialog(
    target: Account,
    onConfirm: () -> Unit,
    onDismiss: () -> Unit,
) {
    val strings = AccountStrings.current
    val commonStrings = CommonStrings.current
    RoundDialog(
        show = true,
        title = strings.dialogSwitchTitle,
        summary = strings.dialogSwitchSummary(accountTitle(target, strings)),
        onDismissRequest = onDismiss
    ) {
        DialogButtons(strings.dialogSwitchConfirm, onConfirm, cancel = commonStrings.cancel, onCancel = onDismiss)
    }
}

@Composable
private fun EditPasswordDialog(
    target: Account,
    onDismiss: () -> Unit,
    onSubmit: (String) -> Unit,
) {
    val strings = AccountStrings.current
    val commonStrings = CommonStrings.current
    var pwd by remember { mutableStateOf("") }
    var visible by remember { mutableStateOf(false) }
    var emptyError by remember { mutableStateOf(false) }
    RoundDialog(
        show = true,
        title = strings.dialogEditPwdTitle,
        summary = strings.dialogEditPwdSummary(target.accountId),
        onDismissRequest = onDismiss
    ) {
        Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            TextField(
                value = pwd, onValueChange = { pwd = it; emptyError = false },
                label = strings.fieldNewPasswordLabel, singleLine = true,
                modifier = Modifier.fillMaxWidth().sensitive(),
                visualTransformation = if (visible) VisualTransformation.None else PasswordVisualTransformation(),
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
                trailingIcon = {
                    AppIconButton(onClick = { visible = !visible }, modifier = Modifier.padding(end = 8.dp)) {
                        Icon(
                            if (visible) Icons.Default.Check else Icons.Default.Edit,
                            contentDescription = if (visible) strings.hidePassword else strings.showPassword,
                        )
                    }
                }
            )
            if (emptyError) Text(strings.errorEmptyPassword, color = DzhzTheme.colors.danger, style = DzhzTheme.type.note)
            DialogButtons(
                commonStrings.save,
                {
                    if (pwd.isBlank()) { emptyError = true; return@DialogButtons }
                    onSubmit(pwd)
                },
                cancel = commonStrings.cancel,
                onCancel = onDismiss,
            )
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
    val strings = AccountStrings.current
    val commonStrings = CommonStrings.current
    RoundDialog(
        show = true,
        title = strings.dialogDeleteTitle,
        summary = when {
            target.isDemoAccount -> strings.dialogDeleteDemoSummary
            deleteCache -> strings.dialogDeleteSummaryWithCache(target.accountId)
            else -> strings.dialogDeleteSummaryKeepCache(target.accountId)
        },
        onDismissRequest = onDismiss
    ) {
        Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            if (!target.isDemoAccount) ChoiceTile(strings.deleteCacheOption, deleteCache, multiple = true, onClick = { onCacheToggle(!deleteCache) })
            DialogButtons(commonStrings.delete, onConfirm, cancel = commonStrings.cancel, onCancel = onDismiss, danger = true)
        }
    }
}

private fun displayAccountId(account: Account): String =
    if (account.isDemoAccount) com.xjtu.toolbox.demo.DemoScheduleSource.STUDENT_ID else account.accountId

private fun accountTitle(account: Account, strings: AccountStringsTable): String =
    if (account.isDemoAccount) strings.demoAccountName
    else account.nickname?.takeIf { it.isNotBlank() } ?: account.accountId

private fun AccountType.localizedName(strings: AccountStringsTable): String = when (this) {
    AccountType.UNDERGRADUATE -> strings.accountTypeUndergraduate
    AccountType.POSTGRADUATE -> strings.accountTypePostgraduate
}

@Composable
private fun accountAccent(account: Account, isActive: Boolean): Color {
    // 当前账号跟主题色；其余账号按账号号轮一个固定色，好区分
    if (isActive) return DzhzTheme.colors.accent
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

private fun lastUsedText(ts: Long, strings: AccountStringsTable): String {
    if (ts <= 0L) return strings.lastUsedNever
    // `System.currentTimeMillis()` → `kotlin.time.Clock`（这一屏现在在 `:core` 的 commonMain，
    // 三个目标都要编：JVM 的墙上时钟写法在 wasm 上不存在；与 `calendar`/`inbox` 那几屏同一条口径）。
    val delta = Clock.System.now().toEpochMilliseconds() - ts
    val min = delta / 60_000L
    return if (min < 60 * 24 * 30) {
        L10nFormat.relativeMinutesAgo(min)
    } else {
        L10nFormat.monthDay(campusDateTimeOf(ts).date)
    }
}
