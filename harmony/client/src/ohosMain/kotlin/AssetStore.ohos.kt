@file:OptIn(kotlinx.cinterop.ExperimentalForeignApi::class)

package com.xjtu.toolbox.platform

import com.xjtu.toolbox.account.AccountStore
import kotlinx.cinterop.*
import platform.AssetStoreKit.AssetApi.OH_Asset_Add
import platform.AssetStoreKit.AssetApi.OH_Asset_FreeResultSet
import platform.AssetStoreKit.AssetApi.OH_Asset_ParseAttr
import platform.AssetStoreKit.AssetApi.OH_Asset_Query
import platform.AssetStoreKit.AssetApi.OH_Asset_Remove
import platform.AssetStoreKit.AssetType.*

actual fun secureKeyValueStore(name: String, legacyFallbackName: String?): KeyValueStore {
    require(name == AccountStore.FILE_NAME && legacyFallbackName == null)
    return AccountAssetStore(name)
}

actual fun wipeSecureStore(name: String) {
    secureKeyValueStore(name).clear()
}

private class AccountAssetStore(name: String) : KeyValueStore, AssetChunks.Storage {
    private val namespace = "dzhz:account:${name.length}:$name:"
    private val namespaceBytes = namespace.encodeToByteArray()
    private val values = AssetChunks(this)

    private fun assetName(key: String) = (namespace + key).encodeToByteArray()

    // Only AccountStore's fixed keys may reach Asset aliases or group labels.
    private fun accountKey(key: String): String {
        if (!AccountStore.isStorageKey(key)) throw SecureStoreUnavailable("key", ASSET_INVALID_ARGUMENT.toInt())
        return key
    }

    override fun getString(key: String): String? = checkData("query") { values.read(accountKey(key)) }

    override fun putString(key: String, value: String?) {
        if (value == null) return remove(key)
        checkData("write") { values.write(accountKey(key), value) }
    }

    override fun getBoolean(key: String, default: Boolean): Boolean {
        val value = getString(key) ?: return default
        return value.toBooleanStrictOrNull() ?: throw invalidAsset("query")
    }

    override fun putBoolean(key: String, value: Boolean) = putString(key, value.toString())
    override fun contains(key: String) = getString(key) != null
    override fun remove(key: String) = values.remove(accountKey(key))
    override fun clear() = removeMatching(ASSET_TAG_DATA_LABEL_CRITICAL_1, namespaceBytes)

    override fun readSecret(alias: String): ByteArray? = memScoped {
        val query = allocArray<Asset_Attr>(2)
        setBlob(query[0], ASSET_TAG_ALIAS, assetName(alias))
        query[1].setNumber(ASSET_TAG_RETURN_TYPE, ASSET_RETURN_ALL)

        val result = alloc<Asset_ResultSet>()
        result.count = 0u
        result.results = null
        val code = OH_Asset_Query(query, 2u, result.ptr).toUInt()
        if (code == ASSET_NOT_FOUND) return@memScoped null
        checkAssetResult("query", code)
        try {
            if (result.count != 1u) throw invalidAsset("query")
            val row = result.results ?: throw invalidAsset("query")
            val secret = OH_Asset_ParseAttr(row, ASSET_TAG_SECRET)?.pointed?.value?.blob
                ?: throw invalidAsset("query")
            if (secret.size !in 1u..MAX_ASSET_SECRET_BYTES.toUInt()) throw invalidAsset("query")
            val data = secret.data ?: throw invalidAsset("query")
            data.readBytes(secret.size.toInt())
        } finally {
            OH_Asset_FreeResultSet(result.ptr)
        }
    }

    override fun writeSecret(alias: String, secret: ByteArray, group: String?) = memScoped {
        val count = if (group == null) 6 else 7
        val attrs = allocArray<Asset_Attr>(count)
        setBlob(attrs[0], ASSET_TAG_ALIAS, assetName(alias))
        setBlob(attrs[1], ASSET_TAG_SECRET, secret)
        setBlob(attrs[2], ASSET_TAG_DATA_LABEL_CRITICAL_1, namespaceBytes)
        attrs[3].setNumber(ASSET_TAG_ACCESSIBILITY, ASSET_ACCESSIBILITY_DEVICE_UNLOCKED)
        attrs[4].setNumber(ASSET_TAG_SYNC_TYPE, ASSET_SYNC_TYPE_NEVER)
        attrs[5].setNumber(ASSET_TAG_CONFLICT_RESOLUTION, ASSET_CONFLICT_OVERWRITE)
        if (group != null) setBlob(attrs[6], ASSET_TAG_DATA_LABEL_CRITICAL_2, assetName(group))
        checkAssetResult("write", OH_Asset_Add(attrs, count.toUInt()).toUInt())
    }

    override fun removeSecret(alias: String) = removeMatching(ASSET_TAG_ALIAS, assetName(alias))

    override fun removeGroup(group: String) =
        removeMatching(ASSET_TAG_DATA_LABEL_CRITICAL_2, assetName(group))

    private fun removeMatching(tag: UInt, bytes: ByteArray) = memScoped {
        val query = alloc<Asset_Attr>()
        setBlob(query, tag, bytes)
        val code = OH_Asset_Remove(query.ptr, 1u).toUInt()
        if (code != ASSET_NOT_FOUND) checkAssetResult("remove", code)
    }

    override fun getInt(key: String, default: Int): Int = unsupportedType()
    override fun putInt(key: String, value: Int): Unit = unsupportedType()
    override fun getStringSet(key: String): Set<String>? = unsupportedType()
    override fun putStringSet(key: String, value: Set<String>): Unit = unsupportedType()

    private fun unsupportedType(): Nothing =
        throw UnsupportedOperationException("Account assets support strings and Booleans")
}

private fun MemScope.setBlob(attr: Asset_Attr, tag: UInt, bytes: ByteArray) {
    attr.tag = tag
    attr.value.blob.size = bytes.size.toUInt()
    attr.value.blob.data = bytes.refTo(0).getPointer(this).reinterpret()
}

private fun Asset_Attr.setNumber(tag: UInt, number: UInt) {
    this.tag = tag
    value.u32 = number
}

private inline fun <T> checkData(operation: String, block: () -> T): T = try {
    block()
} catch (_: InvalidAssetData) {
    throw invalidAsset(operation)
} catch (_: CharacterCodingException) {
    throw invalidAsset(operation)
}

private fun invalidAsset(operation: String) =
    SecureStoreUnavailable(operation, ASSET_DATA_CORRUPTED.toInt())

private fun checkAssetResult(operation: String, code: UInt) {
    if (code != ASSET_SUCCESS) throw SecureStoreUnavailable(operation, code.toInt())
}
