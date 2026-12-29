package com.xjtu.toolbox.account

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.xjtu.toolbox.account.l10n.AccountStrings
import com.xjtu.toolbox.error.FriendlyError
import com.xjtu.toolbox.l10n.UiText
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch

/** Form state lives with the caller's UI. Credentials stay in the submitted operation. */
class ProfileLoginState {
    var busy by mutableStateOf(false)
        private set
    var errorText by mutableStateOf<UiText?>(null)
        private set
    var error: String?
        get() = errorText?.resolve()
        set(value) {
            errorText = value?.let(UiText::raw)
        }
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
            errorText = null
            progress = 0.1f
            try {
                authenticate()
                ensureActive()
                progress = 1f
            } catch (cancel: CancellationException) {
                throw cancel
            } catch (failure: Exception) {
                ensureActive()
                errorText = if (rejected(failure)) {
                    UiText.dynamic { AccountStrings.of(it).loginInvalidCredentials }
                } else {
                    FriendlyError.uiText(failure) { AccountStrings.of(it).actionLogin }
                }
                return@launch
            } finally {
                busy = false
            }
            onSuccess()
        }
    }
}
