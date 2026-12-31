package com.xjtu.toolbox.profile

import com.xjtu.toolbox.auth.LoginType
import com.xjtu.toolbox.auth.SessionManager
import com.xjtu.toolbox.auth.SilentReAuth
import com.xjtu.toolbox.auth.ensureSite
import com.xjtu.toolbox.ss.SsProfileApi
import kotlin.coroutines.EmptyCoroutineContext
import kotlinx.coroutines.withContext

/**
 * 现取整份学工资料，登录失败的类型原样抛出。[interactive] 为 false 时进站登录和中途补登都静默：
 * 撞上短信验证直接抛出，不发短信也不弹窗。用户点了重试或查看敏感信息才传 true。
 */
suspend fun SessionManager.loadStudentInfo(interactive: Boolean): StudentInfoDoc? =
    withContext(if (interactive) EmptyCoroutineContext else SilentReAuth()) {
        val site = ensureSite(LoginType.SS, userInitiated = true, silent = !interactive)
        studentInfoDoc(SsProfileApi(site).load(SsProfileApi.Part.entries))
    }
