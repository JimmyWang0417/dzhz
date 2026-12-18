package com.xjtu.toolbox.platform

import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import com.xjtu.toolbox.harmony.Host
import com.xjtu.toolbox.harmony.HostError
import kotlinx.coroutines.launch

@Composable
actual fun rememberSaveTextFile(): (fileName: String, text: String) -> Unit {
    val scope = rememberCoroutineScope()
    return remember(scope) {
        { fileName, text ->
            scope.launch {
                try {
                    Host.call("save", text, fileName)
                    showBriefMessage(saveTextMessage(fileName, true))
                } catch (e: HostError) {
                    if (!e.message.orEmpty().startsWith("已取消")) showBriefMessage(saveTextMessage(fileName, false))
                }
            }
        }
    }
}

@Composable
actual fun rememberPickTextFile(onLoaded: (String) -> Unit, onError: (String) -> Unit): () -> Unit {
    val scope = rememberCoroutineScope()
    val loaded = rememberUpdatedState(onLoaded)
    val failed = rememberUpdatedState(onError)
    return remember(scope) {
        {
            scope.launch {
                val text = try {
                    Host.call("pickText", "")
                } catch (e: HostError) {
                    if (!e.message.orEmpty().startsWith("已取消")) failed.value(TEXT_READ_FAILURE)
                    return@launch
                }
                loaded.value(text)
            }
        }
    }
}
