package com.xjtu.toolbox.auth

/** 使用 SubjectPublicKeyInfo DER 公钥执行 RSA/ECB/PKCS1Padding 加密。 */
internal expect fun casRsaPkcs1(spki: ByteArray, message: ByteArray): ByteArray

/** 计算 SHA-256 摘要。 */
internal expect fun casSha256(message: ByteArray): ByteArray

/** 计算 MD5 摘要。 */
internal expect fun casMd5(message: ByteArray): ByteArray

/** 执行 AES-128-CBC（PKCS5/PKCS7 填充）加解密。 */
internal expect fun casAesCbc128(key: ByteArray, iv: ByteArray, input: ByteArray, decrypt: Boolean): ByteArray

/** 执行 WebVPN 域名编解码所需的 AES-128-CFB 加解密（协议约定 IV 与密钥相同）。 */
internal expect fun webVpnAesCfb128(key: ByteArray, input: ByteArray, decrypt: Boolean): ByteArray
