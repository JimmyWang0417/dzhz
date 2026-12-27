package com.xjtu.toolbox.profile

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.*
import androidx.compose.ui.platform.LocalContext
import com.xjtu.toolbox.account.AccountContext
import com.xjtu.toolbox.nav.MobileStudent
import com.xjtu.toolbox.auth.AppLoginState
import com.xjtu.toolbox.demo.DemoStudent
import com.xjtu.toolbox.hello.HelloProfile
import com.xjtu.toolbox.hello.HelloProfileStore
import kotlinx.coroutines.CompletableDeferred

@Composable
fun rememberAppStudent(
    loginState: AppLoginState,
    accountManager: com.xjtu.toolbox.account.AccountManager,
    demo: DemoStudent?,
): MobileStudent {
    val epoch = AccountContext.switchEpoch
    val ctx = LocalContext.current
    val accountId = if (demo == null) loginState.accountId else com.xjtu.toolbox.account.DEMO_ACCOUNT_ID
    val initial = remember(accountId, epoch) {
        if (demo != null) HelloProfile(
            name = demo.name, sno = demo.studentId, departmentName = demo.department,
            professionName = demo.major, className = demo.className, academyName = demo.academy,
            campusName = demo.campus, grade = demo.grade, schoolingLen = demo.schoolingYears, cardId = demo.cardNumber,
        ) else accountId.takeIf { it.isNotBlank() }?.let { HelloProfileStore.cached(ctx, it) }
    }
    return key(accountId, epoch) {
        var pending by remember { mutableStateOf<CompletableDeferred<DeviceVerificationResult>?>(null) }
        val launcher = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
            pending?.complete(if (result.resultCode == android.app.Activity.RESULT_OK)
                DeviceVerificationResult.VERIFIED else DeviceVerificationResult.DENIED)
            pending = null
        }
        MobileStudent(
            epoch = epoch,
            accountId = accountId,
            cachedProfile = { initial },
            refreshProfile = { if (demo == null) HelloProfileStore.ensure(ctx, accountManager) else initial },
            cache = remember(accountId, epoch) {
                if (demo == null && accountId.isNotBlank()) com.xjtu.toolbox.data.DataCache(ctx, accountId) else null
            },
            fetch = { if (demo == null) StudentInfoSource.fetch(loginState) else StudentInfoSource.demo(demo) },
            isCurrent = { epoch == AccountContext.switchEpoch && (demo != null || loginState.accountId == accountId) },
            verify = { title, description ->
                val km = ctx.getSystemService(android.content.Context.KEYGUARD_SERVICE) as? android.app.KeyguardManager
                val intent = km?.takeIf { it.isKeyguardSecure }?.createConfirmDeviceCredentialIntent(title, description)
                if (intent == null) DeviceVerificationResult.MISSING else {
                    val answer = CompletableDeferred<DeviceVerificationResult>()
                    pending = answer
                    try {
                        launcher.launch(intent)
                        answer.await()
                    } finally {
                        if (pending === answer) pending = null
                    }
                }
            },
        )
    }
}
