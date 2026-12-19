package com.xjtu.toolbox.account

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.xjtu.toolbox.error.FriendlyError
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch

/** Form state lives with the caller's UI. Credentials stay in the submitted operation. */
class ProfileLoginState {
    var busy by mutableStateOf(false)
        private set
    var error by mutableStateOf<String?>(null)
    var progress by mutableStateOf(0f)
        private set

    /** Called on the UI thread. Enter synchronously so a second tap cannot enqueue another login. */
    fun submit(
        scope: CoroutineScope,
        enabled: Boolean,
        rejected: (Exception) -> Boolean,
        onSuccess: () -> Unit = {},
        authenticate: suspend () -> Unit,
    ) {
        if (!enabled || busy) return
        scope.launch(start = CoroutineStart.UNDISPATCHED) {
            ensureActive()
            busy = true
            error = null
            progress = 0.1f
            try {
                authenticate()
                ensureActive()
                progress = 1f
            } catch (cancel: CancellationException) {
                throw cancel
            } catch (failure: Exception) {
                ensureActive()
                error = if (rejected(failure)) "学号或密码错误，请检查后再试"
                    else FriendlyError.of(failure, "登录")
                return@launch
            } finally {
                busy = false
            }
            onSuccess()
        }
    }
}
