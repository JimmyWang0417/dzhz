package com.xjtu.toolbox.auth

internal expect fun casRsaPkcs1(spki: ByteArray, message: ByteArray): ByteArray
internal expect fun casSha256(message: ByteArray): ByteArray
