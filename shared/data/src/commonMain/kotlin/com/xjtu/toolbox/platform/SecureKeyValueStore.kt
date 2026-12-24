package com.xjtu.toolbox.platform

/** 底层密文存储无法读取或提交资产；键不存在仍单独通过 null 表示。 */
class SecureStoreUnavailable(val operation: String, val status: Int) :
    IllegalStateException("Secure store $operation failed ($status)")
