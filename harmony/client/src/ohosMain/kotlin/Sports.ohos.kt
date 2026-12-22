package com.xjtu.toolbox.harmony

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.xjtu.toolbox.account.KtorAccounts
import com.xjtu.toolbox.auth.casSha256
import com.xjtu.toolbox.fitness.*
import com.xjtu.toolbox.platform.base64UrlEncode
import com.xjtu.toolbox.platform.reconciliationStore
import com.xjtu.toolbox.sports.SportsWriteJournal
import com.xjtu.toolbox.sports.SportsWriteStore
import com.xjtu.toolbox.util.toHex
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive

/** Only the current browser instance may supply observations to the shared detector. */
internal class RunWindow(
    private val accounts: KtorAccounts,
    private val epoch: Long,
    private val accountId: String,
    private val close: (Boolean) -> Unit,
) {
    fun current() = accounts.ownsSession(epoch, accountId)

    fun enqueue(start: () -> Unit) {
        accounts.withIdentityLock { if (current()) start() }
    }

    private val notice = com.xjtu.toolbox.sports.RunInterruptionNotice()
    fun locationChanged(status: String) {
        if (!current()) return
        when (status) {
            "precisionDenied" -> Host.notify(com.xjtu.toolbox.browser.BrowserPreferences.PRECISE_LOCATION_REQUIRED)
            "active" -> Host.notify(com.xjtu.toolbox.sports.RUN_BACKGROUND_ACTIVE)
            "unavailable" -> Host.notify(com.xjtu.toolbox.sports.RUN_BACKGROUND_UNAVAILABLE)
            "interrupted" -> notice.stopped()
            "visible" -> if (notice.poll(running, true)) Host.notify(com.xjtu.toolbox.sports.RUN_INTERRUPTED)
        }
    }

    private val detector = com.xjtu.toolbox.sports.RunStartDetector()
    private val clock = kotlin.time.TimeSource.Monotonic.markNow()

    fun observe(url: String, raw: String, foreground: Boolean): Boolean {
        val sample = if (com.xjtu.toolbox.sports.isRunPage(url))
            com.xjtu.toolbox.sports.parseRunObservation(raw) else null
        if (sample == null) {
            detector.reset()
            return false
        }
        return detector.observe(clock.elapsedNow().inWholeMilliseconds, foreground, sample.first, sample.second)
    }

    private var visited = false
    var running by mutableStateOf(false)
        private set

    fun navigated(url: String) {
        running = com.xjtu.toolbox.sports.isRunPage(url)
        if (!running) {
            detector.reset()
            notice.poll(false, false)
        }
        if (running) visited = true
    }

    fun leave() { if (current()) close(visited) }
}

internal class HarmonySports(private val accounts: KtorAccounts, private val epoch: Long) {
    suspend fun runEntry(accountId: String): Result<String> = try {
        if (!accounts.ownsSession(epoch, accountId)) throw CancellationException("账号已切换")
        val entry = accounts.withAccount(epoch) { it.sportsRunEntry() }
        currentCoroutineContext().ensureActive()
        if (!accounts.ownsSession(epoch, accountId)) throw CancellationException("账号已切换")
        Result.success(entry)
    } catch (cancel: CancellationException) {
        throw cancel
    } catch (_: Exception) {
        currentCoroutineContext().ensureActive()
        Result.failure(IllegalStateException("校园体育登录未完成，请返回后重试。"))
    }

    val sports: CampusSportsSource = CampusSportsService(object : CampusSportsTransport {
        override suspend fun moduleUrl(module: SportsFitnessModule) =
            accounts.withAccount(epoch) { it.sportsModule(module) }

        override suspend fun request(path: String, fields: Map<String, Any>, legacy: Boolean, write: Boolean) =
            accounts.withAccount(epoch) { it.sportsCall(path, fields, legacy, write) }
    })

    val fitness = phoneFitnessSource(accounts, epoch)
}

internal fun phoneFitnessSource(accounts: KtorAccounts, epoch: Long, interactive: Boolean = true): FitnessSource =
    FitnessScoreSource { path, fields, legacy ->
        accounts.withAccount(epoch) { it.fitnessScoreBody(path, fields, legacy, interactive) }
    }

private fun journalName(accountId: String): String {
    require(accountId.isNotBlank())
    return "sports_pending_write_${base64UrlEncode(accountId.encodeToByteArray())}"
}

internal fun sportsWriteStore(accountId: String): SportsWriteStore {
    val name = journalName(accountId)
    val store = reconciliationStore(name)
    val journal = object : SportsWriteJournal() {
        override val coordinationKey: Any = name
        override fun read(): String? = store.getString("pending")
        override fun write(text: String) = store.putString("pending", text)
    }
    return SportsWriteStore(journal) { casSha256(it).toHex() }
}
