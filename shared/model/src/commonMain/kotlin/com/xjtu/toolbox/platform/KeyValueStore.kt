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

    /** 包含迁移前残留的旧副本，即使当前后端已有墓碑记录。 */
    fun keysForEviction(): Set<String> = keys()

    /** 显式清除缓存时同时丢弃该键迁移前的旧副本。 */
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

    /**
     * 以单次持久提交把本 store 整体替换为 [entries]（包括空表）。
     * 不支持原子替换的后端应在改动任何值之前抛出 [UnsupportedOperationException]。
     */
    fun replaceAllDurably(entries: Map<String, String>) {
        throw AtomicReplaceUnavailable()
    }

    /** 用户明确丢弃整个私有分区时调用。文件后端不应依赖可解码的旧内容。 */
    fun erasePartition() = clear()
}

private class AtomicReplaceUnavailable : UnsupportedOperationException()

/** 仅用于未发布的备用槽。逐键写失败时调用方必须保留当前槽，下次重新构建备用槽。 */
internal fun KeyValueStore.stageSnapshotDurably(entries: Map<String, String>) {
    try {
        replaceAllDurably(entries)
    } catch (_: AtomicReplaceUnavailable) {
        clear()
        if (entries.isEmpty()) putStringDurably(BULK_REPLACE_FLUSH_KEY, null)
        for ((key, value) in entries) putStringDurably(key, value)
    }
}

private const val BULK_REPLACE_FLUSH_KEY: String = "__replace_flush$WRITTEN_AT_SUFFIX"

/** 建一个具名存储。同一 [name] 应始终使用相同的损坏文件处理策略。 */
expect fun keyValueStore(name: String, retainCorruptCopy: Boolean = true): KeyValueStore

/** 可选接口：供私有快照可能被其他进程替换的后端实现。 */
interface ProcessSnapshotStore : KeyValueStore {
    /** 简短的同步读/改/写操作；切勿在其中执行网络请求或用户交互。 */
    fun <T> withFreshSnapshot(block: () -> T): T
}

fun <T> KeyValueStore.withFreshSnapshot(block: () -> T): T =
    if (this is ProcessSnapshotStore) withFreshSnapshot(block) else block()
