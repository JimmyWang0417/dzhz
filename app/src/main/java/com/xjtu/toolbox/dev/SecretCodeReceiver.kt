// l10n-ignore-file (developer-only secret dialer code)
package com.xjtu.toolbox.dev

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import com.xjtu.toolbox.MainActivity

class SecretCodeReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.dataString != "android_secret_code://3949338") return
        when (intent.action) {
            "android.provider.Telephony.SECRET_CODE", "android.telephony.action.SECRET_CODE" -> Unit
            else -> return
        }
        if (!DemoOptions.unlock(context)) return
        com.xjtu.toolbox.platform.showBriefMessage("开发者选项已打开")
        context.startActivity(MainActivity.internalLaunchIntent(context, DemoOptions.LAUNCH_ID))
    }
}
