package com.xjtu.toolbox.auth

import java.nio.charset.Charset

internal actual fun decodeCampusGbk(bytes: ByteArray): String =
    String(bytes, Charset.forName("GB18030"))
