package com.xjtu.toolbox.platform

/** iOS：与桌面同语义，恒 null（调用方退回本机随机 ID）。identifierForVendor 卸载重装会变，不拿它冒充稳定标识。 */
actual fun deviceInstallId(salt: String): String? = null
