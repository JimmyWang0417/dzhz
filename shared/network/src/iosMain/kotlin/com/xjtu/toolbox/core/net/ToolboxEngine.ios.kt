package com.xjtu.toolbox.core.net

import io.ktor.client.engine.HttpClientEngine
import io.ktor.client.engine.darwin.Darwin

/** iOS 用 Darwin 引擎（NSURLSession）。其余超时 / 重试由 [createToolboxClient] 之上的各调用方自己配，与其它端一致。 */
actual fun toolboxEngine(): HttpClientEngine = Darwin.create()
