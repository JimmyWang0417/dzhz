package com.xjtu.toolbox.ios

import io.github.dzhz.ui.theme.DzhzTheme
import io.github.dzhz.ui.controls.Icon
import io.github.dzhz.ui.controls.Text
import io.github.dzhz.ui.controls.NamePlate
import io.github.dzhz.ui.surface.SolidCard
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.ErrorOutline
import androidx.compose.material.icons.filled.QrCodeScanner
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathFillType
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.xjtu.toolbox.campus.IosCampusSession
import com.xjtu.toolbox.campus.casQrTransport
import com.xjtu.toolbox.library.LibraryFocus
import com.xjtu.toolbox.library.LibrarySeatQr
import com.xjtu.toolbox.library.focusTarget
import com.xjtu.toolbox.library.parseLibrarySeatQr
import com.xjtu.toolbox.nav.AppRoute
import com.xjtu.toolbox.qrlogin.CasQrLogin
import io.github.dzhz.ui.motion.DrawCheckmark
import io.github.dzhz.ui.feedback.LoadingState
import io.github.dzhz.ui.controls.PillButton
import io.github.dzhz.ui.controls.TextLink
import io.github.dzhz.ui.glass.GlassPageTopAppBar
import io.github.dzhz.ui.glass.GlassToolbarActionButton
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import com.xjtu.toolbox.ios.l10n.IosStrings

private sealed interface ScanState {
    data object Asking : ScanState
    data object Denied : ScanState
    data object Scanning : ScanState
    data object Notifying : ScanState
    class Confirm(val scan: CasQrLogin.Result.Scanned) : ScanState
    data object Authorizing : ScanState
    data object Success : ScanState
    class Failed(val message: String, val canRescan: Boolean = true, val title: String = IosStrings.current.scanCannotLogin) : ScanState
}

/** 从首页等处打开的扫一扫。从「我的」右上角进来的是外壳里长出来的一层，内容同一份。 */
@Composable
internal fun IosQrScanPage(context: IosPageContext) = IosScanScreen(context, context.back) { seat ->
    LibraryFocus.request(seat.focusTarget())
    // 先把扫一扫退掉，从图书馆返回时不会又回到相机
    context.back()
    context.open(AppRoute.Library)
}

/**
 * 扫一扫：电脑端的统一身份认证登录码，或图书馆桌面上的座位码。
 * 座位码只认出来，交给图书馆页定位，预约仍要在那边手动确认。
 */
@Composable
internal fun IosScanScreen(context: IosPageContext, onBack: () -> Unit, onSeat: (LibrarySeatQr) -> Unit) {
    val session = context.session
    // 换了账号就从头来，旧账号扫到一半的授权不能接着用
    key(session) {
        ScanContent(
            session = session,
            accountLabel = remember { accountLabel(context) },
            onBack = onBack,
            onSeat = onSeat,
        )
    }
}

/** 确认页上要写清是哪个账号：昵称和学号都有就都写。 */
private fun accountLabel(context: IosPageContext): String? {
    val account = context.workspace.accounts.current().active?.takeIf { it.accountId == context.session?.accountId } ?: return null
    return listOfNotNull(account.nickname?.takeIf { it.isNotBlank() }, account.accountId).joinToString(" · ")
}

@Composable
private fun ScanContent(
    session: IosCampusSession?,
    accountLabel: String?,
    onBack: () -> Unit,
    onSeat: (LibrarySeatQr) -> Unit,
) {
    val scope = rememberCoroutineScope()
    var state by remember { mutableStateOf<ScanState>(ScanState.Asking) }
    LaunchedEffect(Unit) { state = if (IosCameraAccess.request()) ScanState.Scanning else ScanState.Denied }

    fun failureOf(result: CasQrLogin.Result): ScanState = when (result) {
        is CasQrLogin.Result.Invalid -> ScanState.Failed(result.reason)
        is CasQrLogin.Result.Expired -> ScanState.Failed(result.detail)
        is CasQrLogin.Result.Failed -> ScanState.Failed(result.detail)
        else -> ScanState.Failed(IosStrings.current.scanNotCompleted)
    }

    fun onDecoded(code: String) {
        if (state != ScanState.Scanning) return
        val seat = parseLibrarySeatQr(code)
        when {
            seat != null -> onSeat(seat)
            !CasQrLogin.isXjtuQrLogin(code) ->
                state = ScanState.Failed(IosStrings.current.scanUnrecognizedQr, title = IosStrings.current.scanUnrecognizedTitle)
            session == null -> state = ScanState.Failed(IosStrings.current.commonNotSignedInCampus, canRescan = false)
            else -> {
                state = ScanState.Notifying
                scope.launch {
                    state = when (val result = CasQrLogin.markScanned(session.casQrTransport(), code)) {
                        is CasQrLogin.Result.Scanned -> ScanState.Confirm(result)
                        else -> failureOf(result)
                    }
                }
            }
        }
    }

    // 只有「确认登录」按钮会走到这里
    fun authorize(confirm: ScanState.Confirm) {
        if (state !== confirm) return
        state = ScanState.Authorizing
        scope.launch {
            val result = confirm.scan.confirm()
            state = if (result == CasQrLogin.Result.Success) ScanState.Success else failureOf(result)
        }
    }

    val scanning = state == ScanState.Scanning
    Box(Modifier.fillMaxSize().background(if (scanning) Color.Black else DzhzTheme.colors.card)) {
        // 取景画面铺到屏幕底边，顶部被标题栏盖住
        if (scanning) {
            Viewfinder(onResult = ::onDecoded) {
                state = ScanState.Failed(IosStrings.current.scanCameraRetry, title = IosStrings.current.scanCameraOpenFailed)
            }
        }
        Column(Modifier.fillMaxSize()) {
            // 标题栏自己让开状态栏，这层底色把状态栏那一段补上，取景画面不会透出来
            Box(Modifier.fillMaxWidth().background(DzhzTheme.colors.card)) {
                GlassPageTopAppBar(
                    title = IosStrings.current.scanTitle,
                    color = DzhzTheme.colors.card,
                    titleColor = DzhzTheme.colors.ink,
                    pinned = true,
                    navigationIcon = {
                        GlassToolbarActionButton(onClick = onBack) {
                            Icon(
                                Icons.AutoMirrored.Filled.ArrowBack,
                                contentDescription = IosStrings.current.commonBack,
                                tint = DzhzTheme.colors.ink,
                            )
                        }
                    },
                )
            }
            Box(Modifier.weight(1f).fillMaxWidth().navigationBarsPadding()) {
                when (val now = state) {
                    ScanState.Asking, ScanState.Scanning -> Unit
                    ScanState.Denied -> ScanCard {
                        ScanTitle(IosStrings.current.scanNeedCameraTitle)
                        ScanDetail(IosStrings.current.cameraPermissionSettings)
                        PrimaryButton(IosStrings.current.commonOpenSettings, IosCameraAccess::openSettings)
                        SecondaryLink(IosStrings.current.commonBack, onBack)
                    }
                    ScanState.Notifying -> ScanCard { LoadingState(IosStrings.current.scanNotifyingPc, compact = true) }
                    is ScanState.Confirm -> ScanCard {
                        ScanIcon(Icons.Filled.QrCodeScanner, DzhzTheme.colors.accent)
                        ScanTitle(IosStrings.current.scanConfirmLoginTitle)
                        ScanDetail(IosStrings.current.scanConfirmLoginDetail(LOGIN_HOST))
                        accountLabel?.let { AccountChip(it) }
                        PrimaryButton(IosStrings.current.scanConfirmLoginTitle) { authorize(now) }
                        Spacer(Modifier.height(8.dp))
                        PillButton(text = IosStrings.current.commonCancel, onClick = { state = ScanState.Scanning }, modifier = Modifier.fillMaxWidth())
                    }
                    ScanState.Authorizing -> ScanCard { LoadingState(IosStrings.current.scanAuthorizing, compact = true) }
                    ScanState.Success -> ScanCard {
                        LaunchedEffect(Unit) {
                            delay(1600)
                            onBack()
                        }
                        DrawCheckmark(size = 72.dp)
                        ScanTitle(IosStrings.current.scanLoginSuccessTitle)
                        ScanDetail(IosStrings.current.scanLoginSuccessDetail)
                    }
                    is ScanState.Failed -> ScanCard {
                        ScanIcon(Icons.Filled.ErrorOutline, DzhzTheme.colors.danger)
                        ScanTitle(now.title)
                        ScanDetail(now.message)
                        if (now.canRescan) {
                            PrimaryButton(IosStrings.current.scanRescan) { state = ScanState.Scanning }
                            SecondaryLink(IosStrings.current.commonBack, onBack)
                        } else {
                            PrimaryButton(IosStrings.current.commonBack, onBack)
                        }
                    }
                }
            }
        }
    }
}

private val LOGIN_HOST = CasQrLogin.ORIGIN.removePrefix("https://")

@Composable
private fun Viewfinder(onResult: (String) -> Unit, onFailure: () -> Unit) {
    Box(Modifier.fillMaxSize()) {
        IosQrCamera.Preview(Modifier.fillMaxSize(), onResult, onFailure)
        Canvas(Modifier.fillMaxSize()) {
            val side = minOf(size.width, size.height) * 0.62f
            val left = (size.width - side) / 2f
            val top = (size.height - side) / 2f
            val right = left + side
            val bottom = top + side
            val corner = 20.dp.toPx()
            // 框外压暗，中间抠掉取景区
            val shade = Path().apply {
                addRect(Rect(0f, 0f, size.width, size.height))
                addRoundRect(RoundRect(Rect(left, top, right, bottom), CornerRadius(corner, corner)))
                fillType = PathFillType.EvenOdd
            }
            drawPath(shade, Color.Black.copy(alpha = 0.5f))
            // 四角短线：每个角一横一竖，从圆角的切点往里画
            val arm = side * 0.16f
            val width = 3.dp.toPx()
            fun line(from: Offset, to: Offset) = drawLine(Color.White, from, to, strokeWidth = width, cap = StrokeCap.Round)
            for (y in listOf(top, bottom)) {
                line(Offset(left + corner, y), Offset(left + corner + arm, y))
                line(Offset(right - corner - arm, y), Offset(right - corner, y))
            }
            for (x in listOf(left, right)) {
                line(Offset(x, top + corner), Offset(x, top + corner + arm))
                line(Offset(x, bottom - corner - arm), Offset(x, bottom - corner))
            }
        }
        Text(
            IosStrings.current.scanHint,
            color = Color.White,
            textAlign = TextAlign.Center,
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .navigationBarsPadding()
                .padding(start = 24.dp, end = 24.dp, bottom = 72.dp)
                .fillMaxWidth(),
        )
    }
}

@Composable
private fun ScanCard(content: @Composable ColumnScope.() -> Unit) {
    Box(Modifier.fillMaxSize().padding(24.dp), contentAlignment = Alignment.Center) {
        SolidCard(Modifier.fillMaxWidth(), color = DzhzTheme.colors.page) {
            Column(
                Modifier.fillMaxWidth().padding(24.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                content = content,
            )
        }
    }
}

@Composable
private fun ScanIcon(icon: ImageVector, tint: Color) {
    Icon(icon, contentDescription = null, tint = tint, modifier = Modifier.size(56.dp))
}

@Composable
private fun ScanTitle(text: String) {
    Text(
        text,
        fontWeight = FontWeight.Bold,
        color = DzhzTheme.colors.ink,
        modifier = Modifier.padding(top = 16.dp),
    )
}

@Composable
private fun ScanDetail(text: String) {
    Text(
        text,
        textAlign = TextAlign.Center,
        color = DzhzTheme.colors.muted,
        modifier = Modifier.padding(top = 8.dp),
    )
}

@Composable
private fun AccountChip(label: String) {
    Spacer(Modifier.height(12.dp))
    NamePlate(label)
}

@Composable
private fun PrimaryButton(text: String, onClick: () -> Unit) {
    Spacer(Modifier.height(20.dp))
    PillButton(text, onClick = onClick, modifier = Modifier.fillMaxWidth(), primary = true)
}

@Composable
private fun SecondaryLink(text: String, onClick: () -> Unit) {
    Spacer(Modifier.height(8.dp))
    TextLink(text = text, onClick = onClick)
}
