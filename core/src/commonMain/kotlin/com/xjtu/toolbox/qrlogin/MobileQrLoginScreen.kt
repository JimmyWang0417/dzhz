package com.xjtu.toolbox.qrlogin

import com.xjtu.toolbox.core.l10n.CoreStrings
import io.github.dzhz.ui.motion.enterOnce
import io.github.dzhz.ui.platform.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import io.github.dzhz.ui.overlay.FullScreenOverlay
import com.xjtu.toolbox.library.LibrarySeatQr
import com.xjtu.toolbox.library.LibraryFocus
import com.xjtu.toolbox.library.focusTarget
import io.github.dzhz.ui.page.LocalPageVisible
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.rememberUpdatedState
import com.xjtu.toolbox.library.parseLibrarySeatQr
import io.github.dzhz.ui.glass.GlassPageTopAppBar
import io.github.dzhz.ui.glass.GlassToolbarActionButton
import kotlinx.coroutines.launch
import top.yukonga.miuix.kmp.basic.Button
import top.yukonga.miuix.kmp.basic.Card
import top.yukonga.miuix.kmp.basic.Icon
import top.yukonga.miuix.kmp.basic.InfiniteProgressIndicator
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.windowInsetsPadding
import top.yukonga.miuix.kmp.basic.ButtonDefaults
import top.yukonga.miuix.kmp.basic.Surface
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.basic.TextButton
import top.yukonga.miuix.kmp.theme.MiuixTheme

private sealed class UiState {
    object NeedPermission : UiState()
    object PermissionDenied : UiState()
    object Scanning : UiState()
    object Notifying : UiState()
    class Confirm(val pending: CasQrLogin.Result.Scanned) : UiState()
    object Authorizing : UiState()
    object Success : UiState()
    data class Error(val message: String, val canRescan: Boolean, val title: String = CoreStrings.current.qrCannotLogin) : UiState()
}

/**
 * 「我的」页扫一扫：电脑端的统一身份认证登录码，或图书馆桌面上的座位码。
 * 座位码不在这里处理，交给 [onLibrarySeat] 跳图书馆页——那边有平面图、我的预约、换座，
 * 这里只负责认码。盖在主界面最外层的整屏浮层，和全局搜索同一套层级，见 [FullScreenOverlay]。
 */
@Composable
fun MobileQrLoginScreen(
    epoch: Long,
    sessionKey: Any?,
    transport: () -> CasQrLogin.Transport?,
    nickname: String?,
    username: String,
    camera: QrCamera,
    onBack: () -> Unit,
    onLibrarySeat: (LibrarySeatQr) -> Unit = {},
) {
    // 重新绑定时一并丢弃旧确认页、相机回调和登录等待。访客仍可识别图书馆座位码。
    key(epoch, username, sessionKey) {
        val bound = remember { if (sessionKey == null) null else transport() }
        FullScreenOverlay {
            QrLoginContent(epoch, bound, nickname, username, camera, onBack, onLibrarySeat)
        }
    }
}

@Composable
private fun QrLoginContent(
    epoch: Long,
    transport: CasQrLogin.Transport?,
    nickname: String?,
    username: String,
    camera: QrCamera,
    onBack: () -> Unit,
    onLibrarySeat: (LibrarySeatQr) -> Unit,
) {
    val scope = rememberCoroutineScope()

    /** 确认页上展示的账号。昵称优先，没有就用学号。 */
    val accountLabel = remember(nickname, username) {
        val nick = nickname?.takeIf { it.isNotBlank() }
        val user = username.takeIf { it.isNotBlank() }
        when {
            nick != null && user != null -> "$nick · $user"
            else -> nick ?: user
        }
    }

    var state by remember { mutableStateOf<UiState>(UiState.NeedPermission) }
    if (state is UiState.NeedPermission) {
        camera.RequestPermission { granted ->
            state = if (granted) UiState.Scanning else UiState.PermissionDenied
        }
    }

    fun toError(r: CasQrLogin.Result): UiState = when (r) {
        is CasQrLogin.Result.Invalid -> UiState.Error(r.reason, canRescan = true)
        is CasQrLogin.Result.Expired -> UiState.Error(r.detail, canRescan = true)
        is CasQrLogin.Result.Failed -> UiState.Error(r.detail, canRescan = true)
        else -> UiState.Error(CoreStrings.current.qrActionIncomplete, canRescan = true)
    }

    fun onDecoded(scanned: String) {
        if (state !is UiState.Scanning) return
        parseLibrarySeatQr(scanned)?.let { onLibrarySeat(it); return }
        if (!CasQrLogin.isXjtuQrLogin(scanned)) {
            state = UiState.Error(CoreStrings.current.qrUnrecognized, canRescan = true, title = CoreStrings.current.qrUnrecognizedTitle)
            return
        }
        val mgr = transport
        if (mgr == null) {
            state = UiState.Error(CoreStrings.current.qrNotLoggedIn, canRescan = false)
            return
        }
        state = UiState.Notifying
        scope.launch {
            state = when (val r = CasQrLogin.markScanned(mgr, scanned)) {
                is CasQrLogin.Result.Scanned -> UiState.Confirm(r)
                else -> toError(r)
            }
        }
    }

    fun runAuthorize(confirm: UiState.Confirm) {
        if (state !== confirm) return
        state = UiState.Authorizing
        scope.launch {
            state = when (val r = confirm.pending.confirm()) {
                is CasQrLogin.Result.Success -> UiState.Success
                else -> toError(r)
            }
        }
    }

    val scanning = state is UiState.Scanning
    val visible = LocalPageVisible.current
    val preview = scanning && visible.value
    val attempt = remember(preview) { ScanAttempt(epoch) }
    DisposableEffect(attempt) { onDispose { attempt.close() } }
    val exit = { attempt.close(); onBack() }
    BackHandler(onBack = exit)

    camera.NavigationAppearance(scanning)

    Box(
        Modifier
            .fillMaxSize()
            .background(
                if (scanning) Color.Black else MiuixTheme.colorScheme.background
            ),
    ) {
        // 取景画面铺到屏幕底边（小白条后面也是），顶部被实色标题栏盖住。
        if (preview) {
            val decode by rememberUpdatedState<(String) -> Unit>(::onDecoded)
            ScanningContent(camera, onResult = { code ->
                if (attempt.accept(visible.value)) decode(code)
            }) {
                if (attempt.accept(visible.value) && state is UiState.Scanning) state = UiState.Error(
                    CoreStrings.current.mobileQrLoginScreenCameraUnavailableCheckPermissionsTry, canRescan = true, title = CoreStrings.current.scanCameraOpenFailed,
                )
            }
        }

        // 不要在这里再补 statusBars 让位：COUI 顶栏自己带 windowInsets 会让，
        // 叠一层就是双倍留白。
        Column(Modifier.fillMaxSize()) {
            // 钉死的小标题：这一页没有可滚动的长内容，大标题只会占掉取景空间，
            // COUI 原版 TopAppBar（pinned = true）就是钉死在折叠态的版本。
            // 外面再套一层同色底：标题栏先让出状态栏再画自己的底色，状态栏那一段要靠这层补上，
            // 状态栏和标题栏才连成一块；标题也不会压在取景画面上看不清。
            Box(Modifier.fillMaxWidth().background(MiuixTheme.colorScheme.background)) {
                // 取景画面是相机流，录不进 COUI 的页面采样层：顶栏照原版钉死小标题的版式，
                // 按钮材质采的是这层不透明顶栏底色（没有页面采样源时也不会崩）。
                GlassPageTopAppBar(
                    title = CoreStrings.current.actionScan,
                    color = MiuixTheme.colorScheme.background,
                    titleColor = MiuixTheme.colorScheme.onSurface,
                    pinned = true,
                    navigationIcon = {
                        GlassToolbarActionButton(onClick = exit) {
                            Icon(
                                Icons.AutoMirrored.Filled.ArrowBack,
                                contentDescription = CoreStrings.current.back,
                                tint = MiuixTheme.colorScheme.onSurface,
                            )
                        }
                    },
                )
            }
            Box(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxSize()
                    .windowInsetsPadding(WindowInsets.navigationBars),
            ) {
                when (val s = state) {
                    is UiState.Scanning -> Unit   // 已在底层铺好

                    is UiState.Notifying -> CenterCard {
                        io.github.dzhz.ui.feedback.LoadingState(message = CoreStrings.current.qrNotifyingPc, compact = true)
                    }

                    is UiState.Confirm -> CenterCard {
                        StatusIcon(Icons.Filled.QrCodeScanner, MiuixTheme.colorScheme.primary)
                        Spacer(Modifier.height(16.dp))
                        Text(
                            CoreStrings.current.qrConfirmLogin,
                            fontWeight = FontWeight.Bold,
                            color = MiuixTheme.colorScheme.onSurface,
                        )
                        Spacer(Modifier.height(8.dp))
                        Text(
                            CoreStrings.current.qrConfirmLoginDesc,
                            textAlign = TextAlign.Center,
                            color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                        )
                        // 把"用哪个账号"摆出来。这是一次授权操作，而原来的文案只说
                        // "将用当前账号登录"——多账号的人根本无从判断当前是哪个。
                        accountLabel?.let { label ->
                            Spacer(Modifier.height(12.dp))
                            Surface(
                                shape = RoundedCornerShape(10.dp),
                                color = MiuixTheme.colorScheme.primary.copy(alpha = 0.10f),
                            ) {
                                Text(
                                    label,
                                    modifier = Modifier.padding(horizontal = 14.dp, vertical = 7.dp),
                                    style = MiuixTheme.textStyles.body2,
                                    fontWeight = FontWeight.Medium,
                                    color = MiuixTheme.colorScheme.primary,
                                )
                            }
                        }
                        Spacer(Modifier.height(20.dp))
                        Button(
                            onClick = { runAuthorize(s) },
                            modifier = Modifier.fillMaxWidth(),
                            // 默认 buttonColors 是中性灰，配 onPrimary 的白字几乎看不清，
                            // 看着还像禁用。主操作要用活力色。
                            colors = ButtonDefaults.buttonColorsPrimary(),
                        ) {
                            Text(CoreStrings.current.qrConfirmLogin, color = MiuixTheme.colorScheme.onPrimary)
                        }
                        Spacer(Modifier.height(8.dp))
                        TextButton(
                            text = CoreStrings.current.cancel,
                            onClick = { state = UiState.Scanning },
                            modifier = Modifier.fillMaxWidth(),
                        )
                    }

                    is UiState.Authorizing -> CenterCard {
                        io.github.dzhz.ui.feedback.LoadingState(message = CoreStrings.current.qrAuthorizing, compact = true)
                    }

                    is UiState.Success -> CenterCard {
                        // 到这一步已经没有别的事可做，让它自己收起来，
                        // 不必让用户为一个纯告知的界面再点一次。按钮保留给手快的人。
                        LaunchedEffect(Unit) {
                            kotlinx.coroutines.delay(1600)
                            onBack()
                        }
                        // 对勾沿路径画出、外圈弹一下；文字随后依次上浮
                        io.github.dzhz.ui.motion.DrawCheckmark(size = 72.dp)
                        Spacer(Modifier.height(16.dp))
                        Text(
                            CoreStrings.current.qrLoginSuccess,
                            fontWeight = FontWeight.Bold,
                            color = MiuixTheme.colorScheme.onSurface,
                            modifier = Modifier.enterOnce(),
                        )
                        Spacer(Modifier.height(8.dp))
                        Text(
                            CoreStrings.current.qrPcLoginDone,
                            color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                            modifier = Modifier.enterOnce(),
                        )
                        Spacer(Modifier.height(20.dp))
                        Button(
                            onClick = onBack,
                            modifier = Modifier.fillMaxWidth(),
                            colors = ButtonDefaults.buttonColorsPrimary(),
                        ) {
                            Text(CoreStrings.current.qrDone, color = MiuixTheme.colorScheme.onPrimary)
                        }
                    }

                    is UiState.Error -> CenterCard {
                        StatusIcon(Icons.Filled.ErrorOutline, Color(0xFFFF3B30))
                        Spacer(Modifier.height(16.dp))
                        Text(
                            s.title,
                            fontWeight = FontWeight.Bold,
                            color = MiuixTheme.colorScheme.onSurface,
                        )
                        Spacer(Modifier.height(8.dp))
                        Text(
                            s.message,
                            textAlign = TextAlign.Center,
                            color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                        )
                        Spacer(Modifier.height(20.dp))
                        if (s.canRescan) {
                            Button(
                                onClick = { state = UiState.Scanning },
                                modifier = Modifier.fillMaxWidth(),
                                colors = ButtonDefaults.buttonColorsPrimary(),
                            ) {
                                Text(CoreStrings.current.qrRescan, color = MiuixTheme.colorScheme.onPrimary)
                            }
                            Spacer(Modifier.height(8.dp))
                            io.github.dzhz.ui.controls.TextLink(text = CoreStrings.current.back, onClick = onBack)
                        } else {
                            Button(
                                onClick = onBack,
                                modifier = Modifier.fillMaxWidth(),
                                colors = ButtonDefaults.buttonColorsPrimary(),
                            ) {
                                Text(CoreStrings.current.back, color = MiuixTheme.colorScheme.onPrimary)
                            }
                        }
                    }

                    is UiState.PermissionDenied -> CenterCard {
                        Text(
                            CoreStrings.current.qrNeedCamera,
                            fontWeight = FontWeight.Bold,
                            color = MiuixTheme.colorScheme.onSurface,
                        )
                        Spacer(Modifier.height(20.dp))
                        Button(
                            onClick = { state = UiState.NeedPermission },
                            modifier = Modifier.fillMaxWidth(),
                            colors = ButtonDefaults.buttonColorsPrimary(),
                        ) {
                            Text(CoreStrings.current.qrReauthorize, color = MiuixTheme.colorScheme.onPrimary)
                        }
                        Spacer(Modifier.height(8.dp))
                        io.github.dzhz.ui.controls.TextLink(text = CoreStrings.current.back, onClick = onBack)
                    }

                    is UiState.NeedPermission -> { }
                }
            }
        }
    }
}

@Composable
private fun ScanningContent(camera: QrCamera, onResult: (String) -> Unit, onFailure: () -> Unit) {
    Box(modifier = Modifier.fillMaxSize().background(Color.Black)) {
        camera.Preview(
            modifier = Modifier.fillMaxSize(),
            onResult = onResult,
            onFailure = onFailure,
        )
        // 取景框：框外压暗 + 四角标记。
        // 原来只有一块半透明白色方块，既不引导对准，在浅色画面上还几乎看不见。
        androidx.compose.foundation.Canvas(Modifier.fillMaxSize()) {
            val side = minOf(size.width, size.height) * 0.62f
            val left = (size.width - side) / 2f
            val top = (size.height - side) / 2f
            val corner = 20.dp.toPx()

            // 挖空的暗层：整屏一块，中间抠掉取景区（EvenOdd）。
            drawPath(
                androidx.compose.ui.graphics.Path().apply {
                    addRect(androidx.compose.ui.geometry.Rect(0f, 0f, size.width, size.height))
                    addRoundRect(
                        androidx.compose.ui.geometry.RoundRect(
                            androidx.compose.ui.geometry.Rect(left, top, left + side, top + side),
                            androidx.compose.ui.geometry.CornerRadius(corner, corner),
                        )
                    )
                    fillType = androidx.compose.ui.graphics.PathFillType.EvenOdd
                },
                Color.Black.copy(alpha = 0.5f),
            )

            // 四角短线，比整圈描边更轻，也更像"取景器"。
            val armLen = side * 0.16f
            val stroke = androidx.compose.ui.graphics.drawscope.Stroke(
                width = 3.dp.toPx(),
                cap = androidx.compose.ui.graphics.StrokeCap.Round,
            )
            val right = left + side
            val bottom = top + side
            listOf(
                // 每个角两条线：水平、垂直
                Triple(left + corner, top, left + corner + armLen to top),
                Triple(left, top + corner, left to top + corner + armLen),
                Triple(right - corner - armLen, top, right - corner to top),
                Triple(right, top + corner, right to top + corner + armLen),
                Triple(left + corner, bottom, left + corner + armLen to bottom),
                Triple(left, bottom - corner - armLen, left to bottom - corner),
                Triple(right - corner - armLen, bottom, right - corner to bottom),
                Triple(right, bottom - corner - armLen, right to bottom - corner),
            ).forEach { (x, y, end) ->
                drawLine(
                    color = Color.White,
                    start = androidx.compose.ui.geometry.Offset(x, y),
                    end = androidx.compose.ui.geometry.Offset(end.first, end.second),
                    strokeWidth = stroke.width,
                    cap = androidx.compose.ui.graphics.StrokeCap.Round,
                )
            }
        }
        Text(
            CoreStrings.current.qrScanHint,
            color = Color.White,
            textAlign = TextAlign.Center,
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .navigationBarsPadding()
                .padding(bottom = 72.dp)
                .fillMaxWidth()
                .padding(horizontal = 24.dp),
        )
    }
}

@Composable
private fun CenterCard(content: @Composable androidx.compose.foundation.layout.ColumnScope.() -> Unit) {
    Box(modifier = Modifier.fillMaxSize().padding(24.dp), contentAlignment = Alignment.Center) {
        // 页面底色是 background，卡片再用默认色就几乎看不出边界。
        Card(
            modifier = Modifier.fillMaxWidth(),
            colors = top.yukonga.miuix.kmp.basic.CardDefaults.defaultColors(
                color = MiuixTheme.colorScheme.surface,
            ),
        ) {
            Column(
                modifier = Modifier.fillMaxWidth().padding(24.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.Center,
                content = content,
            )
        }
    }
}

@Composable
private fun StatusIcon(icon: androidx.compose.ui.graphics.vector.ImageVector, tint: Color) {
    Icon(
        icon,
        contentDescription = null,
        tint = tint,
        modifier = Modifier.size(56.dp),
    )
}


/** Camera callbacks are delivered on the UI thread. Each rescan creates a new attempt. */
internal class ScanAttempt(private val epoch: Long) {
    private val owner = LibraryFocus.Owner()
    private var closed = false
    fun close() { closed = true }
    fun accept(visible: Boolean): Boolean {
        if (closed || !visible || epoch != com.xjtu.toolbox.account.AccountContext.switchEpoch || !owner.current()) return false
        closed = true
        return true
    }
}

/** A seat code only focuses the map. The destination still requires explicit reservation confirmation. */
fun openScannedSeat(seat: LibrarySeatQr, dismiss: () -> Unit, open: (LibraryFocus.Request) -> Unit) {
    val request = LibraryFocus.Request(seat.focusTarget())
    dismiss()
    if (request.current()) open(request)
}
