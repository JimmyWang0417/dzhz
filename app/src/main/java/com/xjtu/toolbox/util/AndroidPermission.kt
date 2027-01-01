package com.xjtu.toolbox.util

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.core.app.ActivityCompat
import androidx.core.content.ContextCompat
import com.xjtu.toolbox.platform.PermissionResult
import com.xjtu.toolbox.platform.SystemPermission
import kotlinx.coroutines.CompletableDeferred

/** 安卓的运行时权限；[names] 一起申请，都给了才算授权。 */
class AndroidPermission(private val context: Context, private vararg val names: String) : SystemPermission {

    override fun granted(): Boolean =
        names.all { ContextCompat.checkSelfPermission(context, it) == PackageManager.PERMISSION_GRANTED }

    @Composable
    override fun rememberRequest(): suspend () -> PermissionResult {
        val answer = remember { arrayOfNulls<CompletableDeferred<Unit>>(1) }
        val launcher = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
            answer[0]?.complete(Unit)
        }
        return remember(launcher) {
            suspend {
                if (!granted()) {
                    val waiting = CompletableDeferred<Unit>().also { answer[0] = it }
                    launcher.launch(arrayOf(*names))
                    waiting.await()
                }
                result()
            }
        }
    }

    /** 拒绝过两次（或勾了不再询问）之后系统不再弹窗，这时「还要不要解释」也变成否。 */
    private fun result(): PermissionResult {
        if (granted()) return PermissionResult.Granted
        val activity = context.findActivity()
        val canAskAgain = activity != null && names.any { ActivityCompat.shouldShowRequestPermissionRationale(activity, it) }
        return if (canAskAgain) PermissionResult.Denied else PermissionResult.Blocked
    }

    override fun openSettings() {
        runCatching {
            context.startActivity(
                Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", context.packageName, null))
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
            )
        }
    }

    private tailrec fun Context.findActivity(): Activity? = when (this) {
        is Activity -> this
        is ContextWrapper -> baseContext.findActivity()
        else -> null
    }
}
