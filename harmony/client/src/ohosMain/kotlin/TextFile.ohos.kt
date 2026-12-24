package com.xjtu.toolbox.platform

import com.xjtu.toolbox.harmony.Host
import com.xjtu.toolbox.harmony.HostError

internal actual suspend fun saveSkikoText(name: String, text: String): TextSave? = try {
    Host.call("save", text, name)
    TextSave.Saved(name)
} catch (failure: HostError) {
    if (failure.message.orEmpty().startsWith("已取消")) null else TextSave.Failed()
}

internal actual suspend fun pickSkikoText(): String? = try {
    Host.call("pickText", "")
} catch (failure: HostError) {
    if (failure.message.orEmpty().startsWith("已取消")) null else throw IllegalStateException(TEXT_READ_FAILURE)
}
