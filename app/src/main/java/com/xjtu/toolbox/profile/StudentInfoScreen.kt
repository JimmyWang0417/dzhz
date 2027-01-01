@file:JvmName("AndroidStudentInfoScreenKt")

package com.xjtu.toolbox.profile

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.saveable.rememberSaveable
import com.xjtu.toolbox.account.AccountContext
import com.xjtu.toolbox.auth.MfaCancelledException
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import com.xjtu.toolbox.account.AccountManager
import com.xjtu.toolbox.account.DEMO_ACCOUNT_ID
import com.xjtu.toolbox.app.l10n.AppStrings
import com.xjtu.toolbox.auth.AppLoginState
import com.xjtu.toolbox.auth.AuthExpiredException
import com.xjtu.toolbox.auth.MfaRequiredException
import com.xjtu.toolbox.auth.SafetyVerifyRequiredException
import com.xjtu.toolbox.demo.DemoStudent
import com.xjtu.toolbox.hello.HelloProfile
import com.xjtu.toolbox.hello.HelloProfileStore
import kotlinx.coroutines.Dispatchers

/**
 * Android 壳薄封装：把本地缓存、统一认证取数、系统锁屏验证、FLAG_SECURE 与小岱页面快照接到共享的
 * `:feature:account` [StudentInfoScreen]。
 */
@Composable
fun StudentInfoScreen(
    loginState: AppLoginState,
    accountManager: AccountManager,
    demo: DemoStudent?,
    onBack: () -> Unit,
) {
    val ctx = LocalContext.current
    val appCtx = ctx.applicationContext
    val accountId = if (demo == null) loginState.accountId else DEMO_ACCOUNT_ID
    val initialProfile = remember(accountId, demo) {
        if (demo != null) HelloProfile(
            name = demo.name, sno = demo.studentId, departmentName = demo.department,
            professionName = demo.major, className = demo.className, academyName = demo.academy,
            campusName = demo.campus, grade = demo.grade, schoolingLen = demo.schoolingYears, cardId = demo.cardNumber,
        ) else accountId.takeIf { it.isNotBlank() }?.let { HelloProfileStore.cached(ctx, it) }
    }
    val acquirePrivacy: () -> () -> Unit = remember(ctx) {
        {
            var c: android.content.Context? = ctx
            while (c != null && c !is android.app.Activity && c is android.content.ContextWrapper) c = c.baseContext
            val window = (c as? android.app.Activity)?.window
            window?.addFlags(android.view.WindowManager.LayoutParams.FLAG_SECURE)
            val release: () -> Unit = {
                window?.clearFlags(android.view.WindowManager.LayoutParams.FLAG_SECURE)
            }
            release
        }
    }
    StudentInfoScreen(
        accountId = accountId,
        initialProfile = initialProfile,
        loadProfile = {
            if (demo == null && accountId.isNotBlank()) HelloProfileStore.ensure(ctx, accountManager) else null
        },
        cachedDoc = {
            if (demo == null) StudentInfoSource.cachedPublic(appCtx, accountId) else null
        },
        fetchDoc = { interactive ->
            if (demo == null) StudentInfoSource.load(loginState, interactive) else StudentInfoSource.demo(demo)
        },
        savePublicDoc = { doc ->
            if (demo == null) StudentInfoSource.savePublic(appCtx, accountId, doc)
        },
        onBack = onBack,
        io = Dispatchers.IO,
        classifyError = ::classifyStudentInfoError,
        rememberAuthLauncher = { onResult ->
            // 注册始终跟随当前页面，旋转后由新页面接收结果。只保存请求归属，不保存验证成功状态。
            var pendingEpoch by rememberSaveable { mutableStateOf<Long?>(null) }
            val launcher = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
                val requested = pendingEpoch
                pendingEpoch = null
                if (requested == AccountContext.switchEpoch) {
                    onResult(
                        if (result.resultCode == android.app.Activity.RESULT_OK) StudentInfoVerifyResult.VERIFIED
                        else StudentInfoVerifyResult.DENIED,
                    )
                }
            }
            val request: (String, String) -> Unit = { title, description ->
                val km = ctx.getSystemService(android.content.Context.KEYGUARD_SERVICE) as? android.app.KeyguardManager
                val intent = km?.takeIf { it.isKeyguardSecure }?.createConfirmDeviceCredentialIntent(title, description)
                if (intent == null) {
                    onResult(StudentInfoVerifyResult.MISSING)
                } else if (pendingEpoch == null) {
                    pendingEpoch = AccountContext.switchEpoch
                    try {
                        launcher.launch(intent)
                    } catch (_: android.content.ActivityNotFoundException) {
                        pendingEpoch = null
                        onResult(StudentInfoVerifyResult.MISSING)
                    }
                }
            }
            request
        },
        onAcquirePrivacy = acquirePrivacy,
        onReportSnapshot = { p, publicFields ->
            // 给小岱：身份、老师和公开字段；个人与敏感级不进页面快照（要读走 student_info 工具，个人级逐次确认、敏感级不给）
            com.xjtu.toolbox.ui.components.ReportToPidai(
                title = AppStrings.current.profileStudentInfoTitle,
                screenshotAllowed = { false },
            ) {
                com.xjtu.toolbox.ui.components.pidaiSnapshot {
                    p?.let {
                        note("身份：" + listOf(it.departmentName, it.professionName, it.gradeLineForSnapshot(), it.className, it.academyName, it.campusName) // l10n-ignore
                            .filter(String::isNotBlank).joinToString("｜"))
                        it.mentorLinesForSnapshot().forEach(::note)
                    }
                    publicFields.forEach { f -> filter(f.caption, f.value) }
                    note("个人与敏感信息不在页面快照里") // l10n-ignore
                }
            }
        },
    )
}

private fun classifyStudentInfoError(error: Exception): StudentInfoError = when (error) {
    is MfaRequiredException, is MfaCancelledException, is SafetyVerifyRequiredException -> StudentInfoError.VERIFICATION_REQUIRED
    is AuthExpiredException -> StudentInfoError.AUTH_EXPIRED
    else -> StudentInfoError.UNAVAILABLE
}

private fun HelloProfile.gradeLineForSnapshot(): String = buildList {
    if (grade > 0) add(AppStrings.current.profileGradeFmt(grade))
    if (schoolingLen > 0) add(AppStrings.current.profileSchoolingLen(schoolingLen))
}.joinToString(" · ")

private fun HelloProfile.mentorLinesForSnapshot(): List<String> = buildList {
    if (counselorName.isNotBlank()) add("辅导员：" + listOf(counselorName, counselorPhone, counselorOffice).filter(String::isNotBlank).joinToString("，")) // l10n-ignore
    if (classTeacherName.isNotBlank()) add("班主任：" + listOf(classTeacherName, classTeacherPhone).filter(String::isNotBlank).joinToString("，")) // l10n-ignore
}
