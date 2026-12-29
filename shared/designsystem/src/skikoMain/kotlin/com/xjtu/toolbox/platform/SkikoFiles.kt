package com.xjtu.toolbox.platform

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import com.xjtu.toolbox.ui.l10n.CommonStrings
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch

/** 在用户手势内启动（浏览器选择器要求）；组合销毁后不再回调结果。 */
@Composable
internal fun <T : Any> rememberFileRequest(
    pick: suspend () -> T?,
    onLoaded: (T) -> Unit,
    onError: (Exception) -> Unit,
): () -> Unit {
    val scope = rememberCoroutineScope()
    val request by rememberUpdatedState(pick)
    val loaded by rememberUpdatedState(onLoaded)
    val failed by rememberUpdatedState(onError)
    return remember(scope) {
        {
            scope.launch(start = CoroutineStart.UNDISPATCHED) {
                ensureActive()
                val result = try {
                    request()
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (failure: Exception) {
                    ensureActive()
                    failed(failure)
                    return@launch
                }
                ensureActive()
                if (result != null) loaded(result)
            }
        }
    }
}

@Composable
actual fun rememberPickTextFile(onLoaded: (String) -> Unit, onError: (String) -> Unit): () -> Unit =
    rememberFileRequest(::pickSkikoText, onLoaded) { onError(it.message.orEmpty().ifEmpty { textReadFailure() }) }

internal sealed interface TextSave {
    data class Saved(val name: String) : TextSave
    data class Download(val name: String) : TextSave
    data class Failed(val reason: String? = null) : TextSave
}

internal fun TextSave.message(fileName: String): String = when (this) {
    is TextSave.Saved -> saveTextMessage(name, true)
    is TextSave.Download -> CommonStrings.current.textFileDownloaded(name)
    is TextSave.Failed -> reason ?: saveTextMessage(fileName, false)
}

@Composable
actual fun rememberSaveTextFile(): (fileName: String, text: String) -> Unit {
    val scope = rememberCoroutineScope()
    return remember(scope) {
        { name, text ->
            scope.launch(start = CoroutineStart.UNDISPATCHED) {
                ensureActive()
                val result = saveSkikoText(name, text)
                ensureActive()
                if (result != null) showBriefMessage(result.message(name))
            }
        }
    }
}

internal expect suspend fun saveSkikoText(name: String, text: String): TextSave?
internal expect suspend fun pickSkikoText(): String?
