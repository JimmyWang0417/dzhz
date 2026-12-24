package com.xjtu.toolbox.auth

import kotlinx.coroutines.flow.StateFlow

/** 界面仅观察既有会话的二次验证请求；校验与重试由会话层负责。 */
interface MfaDialogSource {
    val activeMfaRequest: StateFlow<MfaDialogRequest?>
    fun attachMfaHost(): () -> Unit
}

interface MfaDialogRequest {
    val siteName: String
    val rejections: StateFlow<Int>
    suspend fun getPhoneNumber(): String
    fun submit(code: String): Boolean
    fun cancel(): Boolean
}
