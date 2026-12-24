package com.xjtu.toolbox.platform

/** 平台能力：键值 / 偏好存储。 */
interface KeyValueStore {
    fun getString(key: String): String?
    fun putString(key: String, value: String?)

    /** 后续写入依赖这一笔成功时使用。异步平台必须等待实际写入，并把失败抛给调用者。 */
    fun putStringDurably(key: String, value: String?) = putString(key, value)
    fun getBoolean(key: String, default: Boolean): Boolean
    fun putBoolean(key: String, value: Boolean)
    fun getInt(key: String, default: Int): Int
    fun putInt(key: String, value: Int)

    /** 长整数和浮点。没有这两种类型的端按文本存；安卓存成 SharedPreferences 原来的类型，旧存档照样读。 */
    fun getLong(key: String, default: Long): Long = getString(key)?.toLongOrNull() ?: default
    fun putLong(key: String, value: Long) = putString(key, value.toString())
    fun getFloat(key: String, default: Float): Float = getString(key)?.toFloatOrNull() ?: default
    fun putFloat(key: String, value: Float) = putString(key, value.toString())

    /** 字符串集合那一档。 */
    fun getStringSet(key: String): Set<String>?

    /** 写一个字符串集合。空集合是合法值（与「键不存在」不同）。 */
    fun putStringSet(key: String, value: Set<String>)

    /** Includes stale pre-migration copies, even when the active backend has a tombstone. */
    fun keysForEviction(): Set<String> = keys()

    /** Explicit cache eviction also discards any pre-migration copy of this key. */
    fun evictCachedValue(key: String) = putStringDurably(key, null)
    fun remove(key: String)

    /** 键是否存在。 */
    fun contains(key: String): Boolean

    /**
     * 本 store 命名空间下的全部键。
     *
     * 只有真的能枚举的端会实现它（Android / 桌面 / Web 都实现了）；套壳实现（凭据保护、
     * 加密存储）与测试替身可以不管，默认返回空集 —— 拿它列已有条目时，空集就当作「这一端不提供」。
     */
    fun keys(): Set<String> = emptySet()

    /** 只清本 store 命名空间下的键，不是清空整个平台的偏好。 */
    fun clear()

    /** 用户明确丢弃整个私有分区时调用。文件后端不应依赖可解码的旧内容。 */
    fun erasePartition() = clear()
}

/** 建一个具名存储。同一 [name] 应始终使用相同的损坏文件处理策略。 */
expect fun keyValueStore(name: String, retainCorruptCopy: Boolean = true): KeyValueStore

/** Optional for backends whose private snapshots can be replaced by another process. */
interface ProcessSnapshotStore : KeyValueStore {
    /** A short synchronous read/modify/write. Never perform network or user interaction inside. */
    fun <T> withFreshSnapshot(block: () -> T): T
}

fun <T> KeyValueStore.withFreshSnapshot(block: () -> T): T =
    if (this is ProcessSnapshotStore) withFreshSnapshot(block) else block()
