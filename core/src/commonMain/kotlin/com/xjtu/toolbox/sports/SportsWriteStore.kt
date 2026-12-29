package com.xjtu.toolbox.sports

import com.xjtu.toolbox.core.l10n.CoreStrings
import com.xjtu.toolbox.fitness.*
import com.xjtu.toolbox.platform.synchronizedBlock
import com.xjtu.toolbox.platform.base64UrlEncode
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

/** Only reconciliation identifiers are retained; never store passwords, reasons or image materials. */
@Serializable
data class PendingSportsWrite(
    val kind: String,
    val id: String = "",
    val term: String = "",
    val before: String = "",
    val attempt: String = "",
) {
    fun canReview(target: SportsDestination, data: SportsPage): Boolean = when (kind) {
        "favorite", "course" -> target == SportsDestination.Course(id, term) && data is SportsPage.Course ||
            kind == "course" && target is SportsDestination.Courses && target.list == SportsCourseList.MINE &&
            data is SportsPage.Courses && data.value.termId == term
        "unknown" -> data is SportsPage.Courses
        else -> false
    }
}

open class SportsWriteJournal {
    open val coordinationKey: Any get() = this
    private var value: String? = null
    open fun read(): String? = value
    open fun write(text: String) { value = text }
}

class SportsWriteStore(
    private val journal: SportsWriteJournal = SportsWriteJournal(),
    // In-memory journals need equality only. Platform journals inject SHA-256.
    private val fingerprint: (ByteArray) -> String = ::base64UrlEncode,
) {
    fun read(): PendingSportsWrite? = synchronizedBlock(lock) { readUnlocked() }

    /** Atomically install this attempt only when no other page has an unresolved write. */
    fun begin(value: PendingSportsWrite): PendingSportsWrite? = synchronizedBlock(lock) {
        require(value.attempt.isNotBlank()) { CoreStrings.current.sportsWriteStoreRequestRecordLacksUniqueAttempt }
        val current = readUnlocked()
        if (current != null) return@synchronizedBlock current
        journal.write(Json.encodeToString(value))
        executing[journal.coordinationKey] = value
        null
    }

    fun isExecuting(value: PendingSportsWrite): Boolean = synchronizedBlock(lock) {
        executing[journal.coordinationKey] == value
    }

    /** Called only by the request owner after its transport has returned or unwound. */
    fun finish(value: PendingSportsWrite, clear: Boolean = false): Boolean = synchronizedBlock(lock) {
        if (!isExecuting(value)) return@synchronizedBlock false
        executing.remove(journal.coordinationKey)
        if (clear) clear(value) else false
    }

    fun save(value: PendingSportsWrite?) {
        synchronizedBlock(lock) { journal.write(Json.encodeToString(value)) }
    }

    /** Clear only the exact attempt being acknowledged; never erase a newer unresolved write. */
    fun clear(expected: PendingSportsWrite): Boolean = synchronizedBlock(lock) {
        if (expected.kind == "unknown" && !expected.attempt.startsWith("corrupt:")) return@synchronizedBlock false
        if (isExecuting(expected)) return@synchronizedBlock false
        if (readUnlocked() != expected) return@synchronizedBlock false
        journal.write(Json.encodeToString(null))
        true
    }

    private fun readUnlocked(): PendingSportsWrite? = runCatching {
        executing[journal.coordinationKey] ?: journal.read()?.let { text ->
            val decoded = runCatching { journalJson.decodeFromString<PendingSportsWrite?>(text) }
            val kind = decoded.getOrNull()?.kind
            if (decoded.isSuccess && (kind == null || kind in setOf("favorite", "course"))) {
                decoded.getOrNull()
            } else if (kind in retiredKinds) {
                // 体测预约与免测已下线，旧记录无处核对，留着只会永久锁住选课；读到即清空，删账号时也不会残留
                runCatching { journal.write(Json.encodeToString(null)) }
                null
            } else {
                // Bind recovery to these exact bytes, so an old dialog cannot erase a replacement journal.
                val snapshot = "${journal.coordinationKey}\u0000$text"
                val marker = fingerprint(snapshot.encodeToByteArray())
                PendingSportsWrite("unknown", attempt = "corrupt:$marker")
            }
        }
    }.getOrElse { PendingSportsWrite("unknown") }

    companion object {
        private val lock = Any()
        private val journalJson = Json { ignoreUnknownKeys = true }
        private val retiredKinds = setOf("book", "cancelBooking", "exemption", "cancelExemption")
        // Process death ends local transports; persisted attempts remain uncertain and are never replayed.
        private val executing = mutableMapOf<Any, PendingSportsWrite>()
    }
}
