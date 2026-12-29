package com.xjtu.toolbox.web

import com.xjtu.toolbox.platform.KeyValueStore
import com.xjtu.toolbox.schedule.KeyValueCustomCourseStore
import com.xjtu.toolbox.web.l10n.WebStrings
import kotlinx.coroutines.CancellationException

/**
 * Web 日程和存档共用的行表。旧标签页会按 ID 读改写旧键，已删行的编号也可能被复用。
 * 首次成功写入时把整表切到独立键，此后即便旧标签页重新写回旧键，也不再把它当成待认领数据。
 */
internal class WebCourseRowsStore(private val backing: KeyValueStore) : KeyValueStore by backing {
    override fun getString(key: String): String? {
        if (key != LEGACY) return backing.getString(key)
        val rows = backing.getString(CURRENT) ?: return backing.getString(LEGACY)
        return rows.takeUnless { it == DELETED }
    }

    override fun putString(key: String, value: String?) = putStringDurably(key, value)

    override fun putStringDurably(key: String, value: String?) {
        if (key != LEGACY) return backing.putStringDurably(key, value)
        val original = if (!backing.contains(CURRENT)) backing.getString(LEGACY) else null
        val rows = value ?: DELETED
        try {
            backing.putStringDurably(CURRENT, rows)
        } catch (failure: Throwable) {
            // localStorage 的主表与时间戳分开写。只在主表已提交时容忍辅助写入失败。
            if (failure is CancellationException || failure is Error || backing.getString(CURRENT) != rows) throw failure
        }
        if (original != null) {
            check(backing.getString(CURRENT) == rows) { WebStrings.current.courseRowsWriteUnconfirmed }
            try {
                if (backing.getString(LEGACY) == original) backing.remove(LEGACY)
            } catch (failure: Throwable) {
                // 新表已经提交。即使无法清理旧副本，也不能让用户重复认领。
                if (failure is CancellationException || failure is Error) throw failure
            }
        }
    }

    override fun remove(key: String) {
        if (key == LEGACY) putStringDurably(key, null) else backing.remove(key)
    }

    override fun contains(key: String): Boolean =
        if (key == LEGACY) getString(key) != null else backing.contains(key)

    private companion object {
        const val LEGACY = KeyValueCustomCourseStore.KEY
        const val CURRENT = "custom_courses.v2"
        // 归档回滚、整表删除后也不回退到旧表。合法行表始终是 JSON 数组。
        const val DELETED = "null"
    }
}
