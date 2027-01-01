package com.xjtu.toolbox.social

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.setValue
import com.xjtu.toolbox.account.AccountContext
import com.xjtu.toolbox.platform.keyValueStore
import com.xjtu.toolbox.platform.synchronizedBlock
import com.xjtu.toolbox.schedule.CourseItem
import com.xjtu.toolbox.util.AppJson
import com.xjtu.toolbox.util.singletonState
import kotlinx.serialization.Serializable
import kotlin.time.Clock

/** 一位好友的课表：匹配页扫到带「完整课表」的码时存下。 */
@Serializable
data class FriendTimetable(
    val id: String,
    val name: String,
    /** 课表所属学期，只叠到同一学期的日程上。 */
    val term: String,
    val courses: List<CourseItem>,
)

/**
 * 存在本机的好友课表，按账号分开，不上传。日程周视图可以挑一位叠上去对比。
 * 对方课表变了就再扫一次，同名同学期的覆盖旧的。
 */
class FriendTimetables private constructor(
    private val suffix: () -> String,
    private val current: () -> Boolean,
) {
    companion object {
        private val store by lazy { keyValueStore("friend_timetables") }
        private val lock = Any()
        private var changes by singletonState { mutableIntStateOf(0) }
        val active = FriendTimetables({ AccountContext.scheduleSuffix(AccountContext.activeAccountId) }) { true }

        fun forAccount(accountId: String, isCurrent: () -> Boolean): FriendTimetables {
            val key = AccountContext.scheduleSuffix(accountId.ifEmpty { null })
            return FriendTimetables({ key }, isCurrent)
        }

        fun clearAccount(accountId: String) = synchronizedBlock(lock) {
            val key = AccountContext.scheduleSuffix(accountId)
            store.putStringDurably("list$key", null)
            store.putStringDurably("overlay$key", null)
            changes += 1
        }
    }

    val revision get() = changes

    private fun read(key: String): List<FriendTimetable> = store.getString("list$key")
        ?.let { runCatching { AppJson.decodeFromString<List<FriendTimetable>>(it) }.getOrNull() }
        .orEmpty()

    fun all(): List<FriendTimetable> = synchronizedBlock(lock) {
        if (current()) read(suffix()).takeIf { current() }.orEmpty() else emptyList()
    }

    fun save(name: String, term: String, courses: List<CourseItem>): FriendTimetable? = synchronizedBlock(lock) {
        if (!current()) return@synchronizedBlock null
        val key = suffix()
        val list = read(key)
        val id = list.firstOrNull { it.name == name && it.term == term }?.id ?: run {
            var next = Clock.System.now().toEpochMilliseconds()
            while (list.any { it.id == "f$next" }) next++
            "f$next"
        }
        val entry = FriendTimetable(id, name, term, courses)
        if (!current()) return@synchronizedBlock null
        write(key, list.filterNot { it.id == id } + entry)
        entry.takeIf { current() }
    }

    fun delete(id: String) = synchronizedBlock(lock) {
        if (!current()) return@synchronizedBlock
        val key = suffix()
        val remaining = read(key).filterNot { it.id == id }
        if (!current()) return@synchronizedBlock
        write(key, remaining)
        if (store.getString("overlay$key") == id) store.putString("overlay$key", null)
    }

    var overlayId: String?
        get() = synchronizedBlock(lock) { if (current()) store.getString("overlay${suffix()}") else null }
        set(value) = synchronizedBlock(lock) {
            if (!current()) return@synchronizedBlock
            store.putString("overlay${suffix()}", value)
            changes += 1
        }

    private fun write(key: String, list: List<FriendTimetable>) {
        store.putString("list$key", AppJson.encodeToString(list))
        changes += 1
    }
}
