package com.xjtu.toolbox.ios

import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.ImageBitmap
import com.xjtu.toolbox.game.GamesScreen
import com.xjtu.toolbox.game.blocks.BlocksScreen
import com.xjtu.toolbox.game.g2048.Gpa2048Screen
import com.xjtu.toolbox.game.go.GoScreen
import com.xjtu.toolbox.game.gomoku.GomokuScreen
import com.xjtu.toolbox.game.hop.HopScreen
import com.xjtu.toolbox.game.net.MobileBleLobbyHost
import com.xjtu.toolbox.game.net.MobileOnlineLobby
import com.xjtu.toolbox.game.net.OnlineLobby
import com.xjtu.toolbox.game.xiangqi.XiangqiScreen
import com.xjtu.toolbox.nav.AppRoute
import io.github.dzhz.ui.platform.decodeImageFull
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import platform.Foundation.NSBundle
import platform.Foundation.NSData
import platform.Foundation.dataWithContentsOfFile

/** 游戏合集和各个小游戏，都在本机玩；三种棋可以走蓝牙联机。 */
@Composable
internal fun IosGamePage(context: IosPageContext, route: AppRoute) {
    val back = context.back
    when (route) {
        AppRoute.Games -> GamesScreen(
            onBack = back,
            onNavigate = context.open,
            supportsOnline = true,
            canOpen = { it.id in IOS_OPENABLE_ROUTE_IDS },
        )
        AppRoute.Game2048 -> Gpa2048Screen(onBack = back)
        AppRoute.GameBlocks -> BlocksScreen(onBack = back)
        AppRoute.GameHop -> HopScreen(onBack = back, landmarkImages = rememberIosHopLandmarks())
        AppRoute.GameGomoku -> GomokuScreen(onBack = back, onlineLobby = rememberIosOnlineLobby())
        AppRoute.GameGo -> GoScreen(onBack = back, onlineLobby = rememberIosOnlineLobby())
        AppRoute.GameXiangqi -> XiangqiScreen(onBack = back, onlineLobby = rememberIosOnlineLobby())
        AppRoute.GameMerge -> IosMergeGame(context)
        else -> IosUnsupportedScreen(route, back)
    }
}

/** 公共的联机大厅接上这台手机的蓝牙与相机，能和安卓对战。离开棋盘页时断开蓝牙。 */
@Composable
private fun rememberIosOnlineLobby(): OnlineLobby {
    val ble = remember { IosBleGatt() }
    DisposableEffect(ble) { onDispose { ble.close() } }
    return remember(ble) { MobileOnlineLobby(MobileBleLobbyHost(ble), bluetooth = ble, camera = IosQrCamera) }
}

/** 顺序与公共层的 LANDMARK_NAMES 一致。 */
private val HOP_LANDMARKS = listOf("library", "gate", "mainhall", "torch", "shell", "monument", "sails", "ihub4", "ihub5")

/** 跳一跳远景的地标图，从安装包里读。少一张名字就会对错，所以不齐就一张都不给，游戏照常玩。 */
@Composable
private fun rememberIosHopLandmarks(): List<ImageBitmap> {
    var images by remember { mutableStateOf<List<ImageBitmap>>(emptyList()) }
    LaunchedEffect(Unit) {
        val loaded = withContext(Dispatchers.Default) {
            HOP_LANDMARKS.mapNotNull { name ->
                NSBundle.mainBundle.pathForResource("hop_landmark_$name", ofType = "webp")
                    ?.let { NSData.dataWithContentsOfFile(it) }
                    ?.let { decodeImageFull(it.toByteArray()) }
            }
        }
        if (loaded.size == HOP_LANDMARKS.size) images = loaded
    }
    return images
}
