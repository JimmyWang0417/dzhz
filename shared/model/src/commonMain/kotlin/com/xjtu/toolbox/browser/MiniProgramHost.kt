package com.xjtu.toolbox.browser

/** Input is the parsed hostname, never the complete URL or its redirect query. */
fun isWeChatMiniProgramHost(host: String?): Boolean =
    host.equals("servicewechat.com", ignoreCase = true) ||
        host?.endsWith(".servicewechat.com", ignoreCase = true) == true
