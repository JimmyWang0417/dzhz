package com.xjtu.toolbox.platform

/** `:data` 的密文键值存储缝：会话内核落 cookie、站点快照、一网通办令牌的那一份。 */
expect fun secureKeyValueStore(name: String, legacyFallbackName: String? = null): KeyValueStore

/** 整份删掉一个密文存储（删账号时用）。 */
expect fun wipeSecureStore(name: String)

/** The backend could not read or commit an asset. A missing key is reported separately. */
class SecureStoreUnavailable(val operation: String, val status: Int) :
    IllegalStateException("Secure store $operation failed ($status)")
