package com.xjtu.toolbox.library

import com.xjtu.toolbox.platform.keyValueStore
import com.xjtu.toolbox.account.AccountContext

/**
 * 座位收藏的唯一一份实现（三端共用）。
 *
 * 座位号只在一个区域里唯一（兴庆、雁塔都有 056，雁塔一楼二楼也重号），所以存成「区域码|座位号」。
 * 旧版只存座位号，看不出是哪个区域的：照旧在各区域都算收藏，取消一次就整条删掉。
 */
object LibraryFavorites {

    private const val PREF_NAME = "library_favorites"
    private const val KEY_FAVORITES = "favorite_seats"
    private const val SEPARATOR = '|'

    private fun store(demo: Boolean) = keyValueStore(
        when {
            demo -> "${PREF_NAME}_demo"
            AccountContext.activeAccountId == null -> PREF_NAME
            else -> "${PREF_NAME}${AccountContext.suffixFor(AccountContext.activeAccountId)}"
        },
    )

    /** 落盘的全部收藏。屏进场读一次。[toggle] 返回的是同一份的更新值。 */
    fun all(demo: Boolean = false): Set<String> = store(demo).getStringSet(KEY_FAVORITES) ?: emptySet()

    /** [saved] 里属于 [areaCode] 的座位号。 */
    fun inArea(saved: Set<String>, areaCode: String): Set<String> = saved.mapNotNullTo(mutableSetOf()) { entry ->
        if (SEPARATOR !in entry) entry
        else entry.substringAfter(SEPARATOR).takeIf { entry.substringBefore(SEPARATOR) == areaCode }
    }

    /** 翻转 [areaCode] 里一个座位的收藏状态，返回写回后的全部收藏。 */
    fun toggle(areaCode: String, seatId: String, demo: Boolean = false): Set<String> {
        val current = all(demo)
        val entry = "$areaCode$SEPARATOR$seatId"
        val next = if (entry in current || seatId in current) current - entry - seatId else current + entry
        store(demo).putStringSet(KEY_FAVORITES, next)
        return next
    }
}
