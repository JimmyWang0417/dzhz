package com.xjtu.toolbox.platform

import com.xjtu.toolbox.account.AccountStore
import com.xjtu.toolbox.agent.SecureAgentConfig
import com.xjtu.toolbox.community.SecureGithubSession

internal const val WEBDAV_CREDENTIALS_STORE = "webdav_credentials"

/** A fixed store name prefixes aliases and Asset group labels. Never derive it from a user. */
internal class AssetPartition(private val name: String, legacyFallbackName: String?) {
    init {
        require(legacyFallbackName == null)
        require(name == AccountStore.FILE_NAME || name == SecureGithubSession.STORE_NAME ||
            name == SecureAgentConfig.STORE_NAME || name == WEBDAV_CREDENTIALS_STORE)
    }

    // Preserve existing campus aliases byte for byte.
    val prefix = "dzhz:account:${name.length}:$name:"

    fun allows(key: String) = when (name) {
        AccountStore.FILE_NAME -> AccountStore.isStorageKey(key)
        SecureGithubSession.STORE_NAME -> SecureGithubSession.isStorageKey(key)
        SecureAgentConfig.STORE_NAME -> SecureAgentConfig.isStorageKey(key)
        WEBDAV_CREDENTIALS_STORE -> key == "username" || key == "password"
        else -> false
    }

    // A single label covers this profile's root, both slots and any interrupted staging writes.
    // Existing stores retain their original labels so old assets remain readable and removable.
    fun ownerLabel(key: String): String? {
        require(allows(key))
        return if (name == SecureAgentConfig.STORE_NAME) prefix + key else null
    }
}

/** Bind the root and both chunk slots to one validated key for the entire operation. */
internal abstract class AssetEntries(partition: AssetPartition, private val key: String) : AssetChunks.Storage {
    private val values = AssetChunks(this)
    protected val ownerBytes = partition.ownerLabel(key)?.encodeToByteArray()

    fun read() = values.read(key)
    fun write(value: String) = values.write(key, value)

    fun remove() {
        // Erase even unpublished fragments in one Asset operation. Propagate removal failures.
        if (ownerBytes != null) removeOwner(ownerBytes) else values.remove(key)
    }

    protected abstract fun removeOwner(label: ByteArray)
}
