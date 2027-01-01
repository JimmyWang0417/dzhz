package com.xjtu.toolbox.sports

import com.xjtu.toolbox.account.AccountContext
import com.xjtu.toolbox.fitness.SportsCourseList
import com.xjtu.toolbox.platform.KeyValueStore
import com.xjtu.toolbox.platform.keyValueStore
import com.xjtu.toolbox.platform.synchronizedBlock
import com.xjtu.toolbox.platform.withFreshSnapshot
import com.xjtu.toolbox.util.AppJson
import kotlin.random.Random
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString

/** 本地挂起的体育写操作日志，用于跨页面与重启后的「结果未确认」核对与解除。 */
@Serializable
internal data class PendingCampusSportsWrite(
    val kind: String,
    val id: String = "",
    val term: String = "",
    val before: String = "",
    val attempt: String = "",
) {
    fun canReview(target: CampusSportsDest, data: CampusSportsPageData): Boolean = when (kind) {
        "favorite", "course" -> (target == CampusSportsDest.Course(id, term) && data is CampusSportsPageData.Course) ||
            (kind == "course" && target is CampusSportsDest.Courses && target.list == SportsCourseList.MINE &&
                data is CampusSportsPageData.Courses && data.value.termId == term)
        "unknown" -> data is CampusSportsPageData.Courses
        else -> false
    }
}

internal class CampusSportsWriteStore(
    private val storeKey: String,
    private val store: KeyValueStore,
) {
    fun read(): PendingCampusSportsWrite? = synchronizedBlock(lock) {
        store.withFreshSnapshot { readUnlocked() }
    }

    fun begin(value: PendingCampusSportsWrite): PendingCampusSportsWrite? = synchronizedBlock(lock) {
        store.withFreshSnapshot {
            require(value.attempt.isNotBlank())
            val current = readUnlocked()
            if (current != null) return@withFreshSnapshot current
            store.putStringDurably(PENDING_KEY, AppJson.encodeToString(value))
            executing[storeKey] = value
            null
        }
    }

    fun isExecuting(value: PendingCampusSportsWrite): Boolean = synchronizedBlock(lock) {
        executing[storeKey] == value
    }

    fun finish(value: PendingCampusSportsWrite, clear: Boolean = false) = synchronizedBlock(lock) {
        if (executing[storeKey] != value) return@synchronizedBlock
        val removed = executing.remove(storeKey)
        if (clear && removed != null) {
            store.withFreshSnapshot {
                if (clearUnlocked(value)) Unit
            }
        }
    }

    fun clear(expected: PendingCampusSportsWrite): Boolean = synchronizedBlock(lock) {
        store.withFreshSnapshot { clearUnlocked(expected) }
    }

    private fun clearUnlocked(expected: PendingCampusSportsWrite): Boolean {
        if (expected.kind == "unknown" && !expected.attempt.startsWith("corrupt:")) return false
        if (executing[storeKey] == expected) return false
        if (readUnlocked() != expected) return false
        store.putStringDurably(PENDING_KEY, null)
        return true
    }

    private fun readUnlocked(): PendingCampusSportsWrite? = runCatching {
        executing[storeKey] ?: store.getString(PENDING_KEY)?.let { text ->
            val decoded = runCatching { AppJson.decodeFromString<PendingCampusSportsWrite?>(text) }
            val kind = decoded.getOrNull()?.kind
            if (decoded.isSuccess && (kind == null || kind in setOf("favorite", "course"))) {
                decoded.getOrNull()
            } else if (kind in retiredKinds) {
                try {
                    store.putStringDurably(PENDING_KEY, null)
                } catch (_: Exception) {
                }
                null
            } else {
                val fingerprint = fnv1aHex("$storeKey\u0000$text")
                PendingCampusSportsWrite("unknown", attempt = "corrupt:$fingerprint")
            }
        }
    }.getOrElse { PendingCampusSportsWrite("unknown") }

    companion object {
        private const val PENDING_KEY = "pending"
        private val lock = Any()
        private val retiredKinds = setOf("book", "cancelBooking", "exemption", "cancelExemption")
        private val executing = mutableMapOf<String, PendingCampusSportsWrite>()

        fun forAccount(accountId: String): CampusSportsWriteStore {
            val name = "sports_pending_write${AccountContext.suffixFor(accountId)}"
            return CampusSportsWriteStore(name, keyValueStore(name))
        }
    }
}

private fun fnv1aHex(input: String): String {
    var hash = 0xcbf29ce484222325uL
    for (byte in input.encodeToByteArray()) {
        hash = hash xor byte.toUByte().toULong()
        hash *= 0x100000001b3uL
    }
    return hash.toString(16).padStart(16, '0')
}

internal fun randomCampusSportsAttemptId(): String =
    buildString(32) {
        repeat(4) {
            append(Random.nextLong().toULong().toString(16).padStart(16, '0').take(8))
        }
    }
