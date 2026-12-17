package com.xjtu.toolbox.auth

import kotlinx.coroutines.flow.StateFlow

/** UI observes the existing session challenge. The session owns verification and retries. */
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
