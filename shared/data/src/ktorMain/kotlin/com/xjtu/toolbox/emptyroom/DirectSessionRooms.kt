// l10n-ignore-file
package com.xjtu.toolbox.emptyroom

import com.xjtu.toolbox.account.KtorAccounts
import com.xjtu.toolbox.auth.CasRequest
import com.xjtu.toolbox.auth.JwxtEndpoint
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlin.concurrent.Volatile
import kotlin.time.Clock

/** Page only. Never attach role selection to the public home feed or a model query. */
internal class DirectSessionRooms(
    private val base: EmptyRoomSource,
    private val current: () -> Boolean,
    private val now: () -> Long = { Clock.System.now().toEpochMilliseconds() },
    private val send: suspend (CasRequest) -> String,
) : EmptyRoomSource by base {
    override val availableSources = base.availableSources + RoomSource.DIRECT
    private data class Key(val campus: String, val building: String, val date: String)
    private class Entry(val rows: List<RoomInfo>, val time: Long)
    private val lock = Mutex()
    @Volatile private var cache = emptyMap<Key, Entry>()

    private suspend fun checkOwner() {
        currentCoroutineContext().ensureActive()
        if (!current()) throw CancellationException("账号已切换")
    }

    private suspend fun checked(request: CasRequest): String {
        checkOwner()
        return send(request).also { checkOwner() }
    }

    override suspend fun rooms(
        campus: String, buildings: Set<String>, date: String, direct: Boolean, force: Boolean,
        onProgress: (Int, Int) -> Unit,
    ): List<RoomInfo> {
        if (!direct) return base.rooms(campus, buildings, date, false, force, onProgress)
        if (buildings.isEmpty()) return emptyList()
        return lock.withLock {
            checkOwner()
            val result = mutableListOf<RoomInfo>()
            val query = DirectRoomQuery(::checked)
            var checkedRole = false
            for (building in buildings) {
                val key = Key(campus, building, date)
                val hit = cache[key]
                if (!force && hit != null && now() - hit.time in 0L until TTL) {
                    result += hit.rows
                    continue
                }
                if (!checkedRole) {
                    val user = checked(CasRequest(JwxtEndpoint.CURRENT_USER.url))
                    val role = DirectRoomQuery.studentRoleToSelect(user)
                    if (role != null) {
                        checked(CasRequest(JwxtEndpoint.CHANGE_ROLE.url, form = listOf("appRole" to role)))
                    }
                    checkedRole = true
                }
                val rows = query.queryDay(campus, building, date, onProgress)
                checkOwner()
                val retained = cache - key
                cache = when {
                    rows.isEmpty() -> retained
                    else -> (if (retained.size >= 32) retained - retained.keys.first() else retained) +
                        (key to Entry(rows, now()))
                }
                result += rows
            }
            checkOwner()
            result.sortedBy { it.name }
        }
    }

    override fun readStaleRooms(campus: String, buildings: Set<String>, date: String, direct: Boolean): Pair<List<RoomInfo>, Long>? {
        if (!direct) return base.readStaleRooms(campus, buildings, date, false)
        if (!current() || buildings.isEmpty()) return null
        val snapshot = cache
        val entries = buildings.map { snapshot[Key(campus, it, date)] ?: return null }
        if (entries.any { it.time > now() } || !current()) return null
        return entries.flatMap { it.rows }.sortedBy { it.name } to entries.minOf { it.time }
    }

    private companion object {
        const val TTL = EmptyRoomStore.DIRECT_RESULT_TTL_DAYS * 86_400_000L
    }
}

internal fun KtorAccounts.directRoomPage(base: EmptyRoomSource, epoch: Long, owner: String) =
    DirectSessionRooms(base, { ownsSession(epoch, owner) }) { request ->
        withAccount(epoch) { it.requestJwxt(request, interactive = true) }
    }
