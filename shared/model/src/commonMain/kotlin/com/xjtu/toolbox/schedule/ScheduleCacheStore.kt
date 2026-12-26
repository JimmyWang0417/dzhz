package com.xjtu.toolbox.schedule

import com.xjtu.toolbox.util.AppJson

/** Shared by the mobile preview and the term-change invalidation path. */
const val HOME_STATS_SNAPSHOT_KEY = "home_stats_snapshot"

/** Address-free service listings in the account's private cache. */
const val OFFICIAL_DIRECTORY_INDEX = "official_directory_index_v1"

/** 「课表族落盘缓存」这条缝：原始 JSON 字符串 + TTL 两个动作，别的一律不管。 */
interface ScheduleCacheStore {
    /** A bound cache can outlive an account switch while its last read finishes. */
    val courseColorOwner: CourseColorOwner get() = CourseColorOwner.current()

    /** 读一段 JSON；不存在、读写错误、或**已过 [ttlMs]**（实现应当顺手把它删掉）返回 null。 */
    fun readJson(key: String, ttlMs: Long): String?

    /** 写一段 JSON。实现要保证「写一半崩掉」不会留下一份读不出来的值。 */
    fun writeJson(key: String, json: String)

    /** 不看过期时间读一段 JSON（联网失败时兜底用）。 */
    fun readJsonStale(key: String): String?

    /** 删掉一个键。 */
    fun dropJson(key: String)

    /** 距上次写入过了多少毫秒；没写过返回 null。不受 TTL 影响。 */
    fun ageMsOfJson(key: String): Long?
}

/** 按类型读一个键；过期、不存在、或读不回来（旧格式损坏）都返回 null。 */
inline fun <reified T> ScheduleCacheStore.readAs(key: String, ttlMs: Long): T? =
    readJson(key, ttlMs)?.let { runCatching { AppJson.decodeFromString<T>(it) }.getOrNull() }

/** 按类型写一个键（写失败不抛）。 */
inline fun <reified T> ScheduleCacheStore.writeAs(key: String, value: T) {
    runCatching { writeJson(key, AppJson.encodeToString(value)) }
}

/** 不看过期时间读一个键（联网失败时兜底用）。 */
inline fun <reified T> ScheduleCacheStore.readStaleAs(key: String): T? =
    readJsonStale(key)?.let { runCatching { AppJson.decodeFromString<T>(it) }.getOrNull() }
