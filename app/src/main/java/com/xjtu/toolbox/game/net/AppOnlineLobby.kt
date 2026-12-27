package com.xjtu.toolbox.game.net

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.platform.LocalContext
import com.xjtu.toolbox.qrlogin.AndroidQrCamera

@Composable
fun rememberAppOnlineLobby(): OnlineLobby {
    val context = LocalContext.current
    return remember(context) {
        val ble = AndroidBleGatt(context)
        MobileOnlineLobby(ble, AndroidQrCamera, permission = { result ->
            val latest = rememberUpdatedState(result)
            val launcher = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
                latest.value(ble.permitted())
            }
            LaunchedEffect(ble) {
                if (ble.permitted()) latest.value(true)
                else launcher.launch(OnlinePermissions.BLE_PERMISSIONS)
            }
        })
    }
}
