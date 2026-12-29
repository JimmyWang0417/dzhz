package com.xjtu.toolbox.pay

import io.github.dzhz.ui.theme.TextSizes
import io.github.dzhz.ui.theme.Corners
import io.github.dzhz.ui.surface.ContinuousRoundedShape
import io.github.dzhz.ui.lists.ListRow
import io.github.dzhz.ui.controls.ChoiceTile
import io.github.dzhz.ui.theme.strong
import io.github.dzhz.ui.theme.DzhzTheme
import io.github.dzhz.ui.controls.Text
import io.github.dzhz.ui.media.CodePlate
import io.github.dzhz.ui.feedback.LoadingArc
import androidx.compose.foundation.background
import io.github.dzhz.ui.surface.SolidCard
import io.github.dzhz.ui.feedback.LoadingState
import io.github.dzhz.ui.feedback.ErrorState
import io.github.dzhz.ui.controls.TextLink

import io.github.dzhz.ui.glass.tabContentBottomPadding
import com.xjtu.toolbox.campus.l10n.CampusStrings
import com.xjtu.toolbox.coupon.formatYuan
import com.xjtu.toolbox.ui.l10n.CommonStrings
import io.github.dzhz.ui.platform.BackHandler
import com.xjtu.toolbox.platform.CodeMatrix
import com.xjtu.toolbox.ui.components.CodeMatrixView
import io.github.dzhz.ui.platform.KeepScreenOn
import com.xjtu.toolbox.account.AccountContext
import com.xjtu.toolbox.platform.keyValueStore
import io.github.dzhz.ui.platform.sensitive
import com.xjtu.toolbox.platform.classifyNetworkFailure
import com.xjtu.toolbox.platform.code128Modules
import com.xjtu.toolbox.platform.qrCodeModules
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

private const val REFRESH_SECONDS = 12
private const val AUTH_TIMEOUT_MS = 20_000L
private const val FETCH_TIMEOUT_MS = 10_000L

/**
 * 付款码屏，Android 与桌面同一份。
 *
 * ## 两端各自的入口
 *
 * - Android：`AppRoot` 里那个 `Dialog` + `AwaitSite` 包着 [com.xjtu.toolbox.pay.PaymentCodeDialog]
 *   （`:app` 的适配，含窗口亮度）；
 * - 桌面：`AppRoute.PaymentCode` → `DesktopSiteGate(校园卡)` → 本屏（`onDismiss` = 回图书馆首页）。
 *
 * @param source 取数（`:data` 的 `PaymentCodeApi`）
 * @param selections 加餐券勾选的落盘
 * @param onDismiss 关闭这一屏（Android = 关弹窗；桌面 = 回图书馆首页）
 */
@Composable
fun PaymentCodeScreen(
    source: PaymentCodeSource,
    selections: PaymentSelectionStore,
    onDismiss: () -> Unit,
) {
    val scope = rememberCoroutineScope()
    val strings = CampusStrings.current

    var isLoading by remember { mutableStateOf(true) }
    var loadingStage by remember { mutableStateOf(strings.payStageConnecting) }
    var errorMessage by remember { mutableStateOf<String?>(null) }
    var barCodeNumber by remember { mutableStateOf("") }
    var qrMatrix by remember { mutableStateOf<CodeMatrix?>(null) }
    var barMatrix by remember { mutableStateOf<CodeMatrix?>(null) }
    var countdown by remember { mutableIntStateOf(REFRESH_SECONDS) }
    var refreshTrigger by remember { mutableIntStateOf(0) }
    var vouchers by remember { mutableStateOf<List<PaymentVoucher>>(emptyList()) }
    var voucherLoadAttempted by remember { mutableStateOf(false) }
    var isVoucherLoading by remember { mutableStateOf(false) }
    var voucherError by remember { mutableStateOf<String?>(null) }
    var selectedVoucherIds by remember(selections) { mutableStateOf(selections.selectedIds()) }
    var selectionConfigured by remember(selections) { mutableStateOf(selections.isConfigured()) }
    var isVoucherSyncing by remember { mutableStateOf(false) }
    var voucherStatusMessage by remember { mutableStateOf<String?>(null) }
    val latestSelectedVoucherIds by rememberUpdatedState(selectedVoucherIds)
    val latestSelectionConfigured by rememberUpdatedState(selectionConfigured)

    BackHandler(enabled = isLoading) {
        onDismiss()
    }

    // 出示付款码时保持亮屏。
    KeepScreenOn(true)

    LaunchedEffect(refreshTrigger) {
        isLoading = true
        errorMessage = null
        loadingStage = strings.payStageConnecting

        val authOk = try {
            withTimeoutOrNull(AUTH_TIMEOUT_MS) {
                source.authenticate()
                true
            }
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (e: Exception) {
            errorMessage = if (classifyNetworkFailure(e) != null) {
                strings.payNetworkFailed
            } else {
                strings.payAuthFailed
            }
            isLoading = false
            return@LaunchedEffect
        }
        if (authOk == null) {
            errorMessage = strings.payAuthTimeout
            isLoading = false
            return@LaunchedEffect
        }

        if (!voucherLoadAttempted) {
            voucherLoadAttempted = true
            isVoucherLoading = true
            voucherError = null
            runCatching {
                withTimeoutOrNull(FETCH_TIMEOUT_MS) { source.getVouchers() }
                    ?: throw RuntimeException("获取超时") // l10n-ignore
            }.onSuccess {
                vouchers = it
            }.onFailure {
                voucherError = com.xjtu.toolbox.error.FriendlyError.of(it, strings.payActionLoadVouchers)
            }
            isVoucherLoading = false
        }

        loadingStage = strings.payStageLoadingCode

        while (isActive) {
            try {
                val code = withTimeoutOrNull(FETCH_TIMEOUT_MS) { source.getBarCode() }
                    ?: throw RuntimeException("获取超时") // l10n-ignore
                if (latestSelectionConfigured) {
                    // 加餐券同步失败不能把已经拿到的付款码换成报错页（#1027）：只在券那一栏提示，码照常显示。
                    // 只同步当前还在券列表里的：用掉、过期的券号留着会每轮都失败
                    val known = vouchers.map { it.showCardId }.toSet()
                    val ids = if (known.isEmpty()) latestSelectedVoucherIds else latestSelectedVoucherIds.filter { it in known }
                    try {
                        source.updateVoucherStatus(ids)
                        voucherStatusMessage = null
                    } catch (e: kotlinx.coroutines.CancellationException) {
                        throw e
                    } catch (e: Exception) {
                        voucherStatusMessage = strings.payVoucherSyncFailed
                    }
                }
                barCodeNumber = code
                qrMatrix = qrCodeModules(code)
                barMatrix = code128Modules(code)
                isLoading = false
                errorMessage = null
            } catch (e: Exception) {
                if (!isActive) return@LaunchedEffect
                errorMessage = com.xjtu.toolbox.error.FriendlyError.of(e, strings.payActionRefresh)
                isLoading = false
            }

            countdown = REFRESH_SECONDS
            repeat(REFRESH_SECONDS) {
                if (!isActive) return@LaunchedEffect
                delay(1000)
                countdown--
            }
        }
    }

    // UI: Card (used inside NavHost dialog() route)
    // 限宽 480dp：弹窗关掉了平台默认宽度（手机上要贴满屏宽），平板横屏时卡片会横跨整屏，
    // 条形码按 FillBounds 被拉成一长条，扫码枪反而读不准。
    SolidCard(Modifier.sensitive().widthIn(max = 480.dp).fillMaxWidth().padding(horizontal = 12.dp)) {
        Column(
            Modifier
                .padding(20.dp)
                .verticalScroll(rememberScrollState()).tabContentBottomPadding()
        ) {
            Text(
                strings.payTitle,
                style = DzhzTheme.type.title,
                fontWeight = FontWeight.Bold
            )
            Spacer(Modifier.height(12.dp))

            when {
                isLoading -> LoadingState(loadingStage, compact = true)

                errorMessage != null -> ErrorState(errorMessage.orEmpty(), onRetry = { refreshTrigger++ }, compact = true)

                else -> {
                    Column(Modifier.fillMaxWidth().padding(vertical = 8.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                        CodePlate(barCodeNumber, Modifier.fillMaxWidth(), onRefresh = { refreshTrigger++ }) {
                        // 编码器编不出（null）时只画下面那串数字，不画假码。
                        if (qrMatrix == null && barMatrix == null) {
                            Text(
                                strings.payCodeImageUnavailable,
                                fontSize = TextSizes.Note,
                                textAlign = TextAlign.Center,
                            )
                        } else {
                            CodeMatrixView(
                                matrix = qrMatrix,
                                // 外边留 1 个模块的白边。
                                quietZoneModules = 1,
                                modifier = Modifier.size(200.dp),
                            )

                            Spacer(Modifier.height(16.dp))

                            CodeMatrixView(
                                matrix = barMatrix,
                                // Code128 阵列已含静默区。
                                quietZoneModules = 0,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(70.dp),
                            )
                        }

                        Spacer(Modifier.height(6.dp))

                        Text(
                            barCodeNumber,
                            fontFamily = FontFamily.Monospace,
                            fontSize = TextSizes.Note,
                            letterSpacing = 1.5.sp
                        )
                        }

                        Spacer(Modifier.height(10.dp))

                        Text(strings.payRefreshHint(countdown), style = DzhzTheme.type.note, color = DzhzTheme.colors.muted)

                        Spacer(Modifier.height(14.dp))

                        VoucherSelectorCard(
                            vouchers = vouchers,
                            // 这一端能不能改勾选：serve 契约没有那个写端点（`canSelectVouchers`）⇒ false 时
                            // 那几行券只读（不画勾选框、整行不可点），不是画一个点了会报错的勾选框
                            canSelect = source.canSelectVouchers,
                            selectedIds = selectedVoucherIds,
                            isLoading = isVoucherLoading,
                            isSyncing = isVoucherSyncing,
                            error = voucherError,
                            statusMessage = voucherStatusMessage,
                            onToggle = { voucher ->
                                val next = if (voucher.showCardId in selectedVoucherIds) {
                                    selectedVoucherIds - voucher.showCardId
                                } else {
                                    selectedVoucherIds + voucher.showCardId
                                }
                                selectedVoucherIds = next
                                selectionConfigured = true
                                selections.save(next)
                                voucherStatusMessage = null
                                isVoucherSyncing = true
                                scope.launch {
                                    try {
                                        source.updateVoucherStatus(next)
                                    } catch (e: Exception) {
                                        voucherStatusMessage = strings.payVoucherSyncRetry
                                    } finally {
                                        isVoucherSyncing = false
                                    }
                                }
                            },
                            onRetry = {
                                isVoucherLoading = true
                                voucherError = null
                                scope.launch {
                                    try {
                                        vouchers = source.getVouchers()
                                    } catch (e: Exception) {
                                        voucherError = com.xjtu.toolbox.error.FriendlyError.of(e, strings.payActionLoadVouchers)
                                    } finally {
                                        isVoucherLoading = false
                                    }
                                }
                            }
                        )
                    }
                }
            }
        }
    }
}


/** 加餐券那一栏。 */
@Composable
private fun VoucherSelectorCard(
    vouchers: List<PaymentVoucher>,
    /** `false` ⇒ 只读展示（不画勾选框、整行也不可点）—— 见 `PaymentCodeSource.canSelectVouchers`。 */
    canSelect: Boolean,
    selectedIds: Set<String>,
    isLoading: Boolean,
    isSyncing: Boolean,
    error: String?,
    statusMessage: String?,
    onToggle: (PaymentVoucher) -> Unit,
    onRetry: () -> Unit
) {
    val strings = CampusStrings.current
    val common = CommonStrings.current
    SolidCard(Modifier.fillMaxWidth(), color = DzhzTheme.colors.page) {
        Column(Modifier.fillMaxWidth().padding(14.dp)) {
            // 一行标题，状态用右边一个词说：暂无可用 / 未使用 / 已选 N 张（只读那一档见 [canSelect]）
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    strings.payVoucherSectionTitle,
                    style = DzhzTheme.type.small.strong,
                    fontWeight = FontWeight.Bold,
                    modifier = Modifier.weight(1f),
                )
                val selected = vouchers.count { it.showCardId in selectedIds }
                when {
                    isLoading || isSyncing -> LoadingArc(size = 18.dp, strokeWidth = 2.dp)
                    error != null -> Unit
                    vouchers.isEmpty() -> Text(strings.payVoucherNone, style = DzhzTheme.type.note, color = DzhzTheme.colors.muted)
                    !canSelect -> Text(strings.payVoucherReadonlyCount(vouchers.size), style = DzhzTheme.type.note, color = DzhzTheme.colors.muted)
                    selected > 0 -> Text(strings.payVoucherSelectedCount(selected), style = DzhzTheme.type.note, color = DzhzTheme.colors.accent)
                    else -> Text(strings.payVoucherUnused, style = DzhzTheme.type.note, color = DzhzTheme.colors.muted)
                }
            }
            when {
                isLoading || (error == null && vouchers.isEmpty()) -> Unit
                error != null -> Row(
                    Modifier.fillMaxWidth().padding(top = 10.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        error,
                        modifier = Modifier.weight(1f),
                        style = DzhzTheme.type.note,
                        color = DzhzTheme.colors.danger,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis
                    )
                    TextLink(text = common.retry, onClick = onRetry)
                }
                else -> Column(Modifier.padding(top = 10.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    vouchers.take(4).forEach { voucher ->
                        val checked = voucher.showCardId in selectedIds
                        val due = strings.payVoucherDue(formatYuan(voucher.amountFen), voucher.endDate.ifBlank { "—" })
                        if (canSelect) ChoiceTile(voucher.voucherName, checked, multiple = true, onClick = { onToggle(voucher) }, note = due)
                        else ListRow(voucher.voucherName, Modifier.clip(ContinuousRoundedShape(Corners.Menu)).background(DzhzTheme.colors.card), note = due, titleLines = 1, noteLines = 1)
                    }
                    if (vouchers.size > 4) {
                        Text(
                            strings.payVoucherMoreCount(vouchers.size - 4),
                            style = DzhzTheme.type.note,
                            color = DzhzTheme.colors.muted
                        )
                    }
                }
            }
            // 只剩出错时才有：成功的状态由标题行右边那个词体现
            if (!statusMessage.isNullOrBlank()) {
                Spacer(Modifier.height(8.dp))
                Text(
                    statusMessage,
                    style = DzhzTheme.type.note,
                    color = DzhzTheme.colors.danger,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }
    }
}

/** Only voucher preferences persist. Keep the captured account even while its page exits. */
@Composable
fun MobilePaymentCode(
    source: PaymentCodeSource,
    accountId: String?,
    onDismiss: () -> Unit,
) {
    key(accountId, source) {
        val selections = remember(accountId) {
            PaymentSelectionStore(keyValueStore("payment_code" + AccountContext.suffixFor(accountId)))
        }
        PaymentCodeScreen(source, selections, onDismiss)
    }
}
