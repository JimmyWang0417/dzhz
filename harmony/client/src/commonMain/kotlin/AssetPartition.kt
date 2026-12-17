package com.xjtu.toolbox.platform

import com.xjtu.toolbox.account.AccountStore
import com.xjtu.toolbox.community.SecureGithubSession

/** A fixed store name prefixes aliases and both Asset group labels. Never derive it from a user. */
internal class AssetPartition(private val name: String, legacyFallbackName: String?) {
    init {
        require(legacyFallbackName == null)
        require(name == AccountStore.FILE_NAME || name == SecureGithubSession.STORE_NAME)
    }

    // Preserve existing campus aliases byte for byte.
    val prefix = "dzhz:account:${name.length}:$name:"

    fun allows(key: String) = when (name) {
        AccountStore.FILE_NAME -> AccountStore.isStorageKey(key)
        SecureGithubSession.STORE_NAME -> SecureGithubSession.isStorageKey(key)
        else -> false
    }
}
