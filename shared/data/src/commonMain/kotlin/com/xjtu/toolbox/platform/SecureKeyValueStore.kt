package com.xjtu.toolbox.platform

/** `:data` 的密文键值存储缝：会话内核落 cookie、站点快照、一网通办令牌的那一份。 */
expect fun secureKeyValueStore(name: String, legacyFallbackName: String? = null): KeyValueStore

/** 整份删掉一个密文存储（删账号时用）。 */
expect fun wipeSecureStore(name: String)

/** 底层密文存储无法读取或提交资产；键不存在仍单独通过 null 表示。 */
class SecureStoreUnavailable(val operation: String, val status: Int) :
    IllegalStateException("Secure store $operation failed ($status)")
