package com.xjtu.toolbox.game.net

import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalContext
import com.xjtu.toolbox.qrlogin.AndroidQrCamera
import com.xjtu.toolbox.util.AndroidPermission

/** 公共的联机大厅接上安卓的蓝牙与相机。只走蓝牙：校园网开了 AP 隔离，局域网直连实测连不上。 */
@Composable
fun rememberAppOnlineLobby(): OnlineLobby {
    val context = LocalContext.current
    return remember(context) {
        MobileOnlineLobby(
            host = BleOnlineLobbyHost(context),
            bluetooth = AndroidPermission(context, *OnlinePermissions.BLE_PERMISSIONS),
            camera = AndroidQrCamera(context),
        )
    }
}
