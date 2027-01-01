// l10n-ignore-file
package com.xjtu.toolbox.mobile

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.xjtu.toolbox.auth.ktorCampusPublicClient
import com.xjtu.toolbox.diagnostics.TelemetryPreferences
import com.xjtu.toolbox.platform.keyValueStore
import io.github.dzhz.ui.controls.AppCheckbox
import io.github.dzhz.ui.controls.Text
import com.xjtu.toolbox.l10n.AppLocale
import com.xjtu.toolbox.l10n.ResolvedLanguage
import io.github.dzhz.ui.overlay.DialogButtons
import io.github.dzhz.ui.overlay.RoundDialog
import io.github.dzhz.ui.theme.DzhzTheme
import io.ktor.client.request.header
import io.ktor.client.request.post
import io.ktor.client.request.setBody
import io.ktor.http.ContentType
import io.ktor.http.contentType
import io.ktor.http.isSuccess
import kotlin.time.Clock
import kotlin.time.Instant
import kotlin.uuid.Uuid
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.IO
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.datetime.TimeZone
import kotlinx.datetime.toLocalDateTime
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

@Serializable
private data class KtorTelemetryEvent(
    val id: String,
    val name: String,
    @SerialName("occurred_at") val occurredAt: String,
    val props: Map<String, String> = emptyMap(),
)

@Serializable
private data class KtorTelemetryBatch(
    @SerialName("schema_version") val schemaVersion: Int,
    val platform: String,
    @SerialName("install_id") val installId: String,
    @SerialName("version_name") val versionName: String,
    @SerialName("version_code") val versionCode: Int,
    val channel: String,
    val events: List<KtorTelemetryEvent>,
)

/**
 * First-party anonymous usage telemetry reporter for Ktor/HarmonyOS hosts.
 *
 * Aligns 1:1 with Android's `TelemetryConsentDialog` + `TelemetryStore` + `TelemetryModels`:
 * - Prompts once after EULA acceptance with "Allow" checked by default.
 * - Unchecking and tapping Continue, tapping "Not now", or dismissing ALWAYS opts out (`disabled`).
 * - Both choices keep a random `install_id` in the isolated `telemetry` store (excluded from backups):
 *   - `enabled`: queues at most one `app_active` event per Beijing calendar day (`Asia/Shanghai`).
 *   - `disabled`: discards pending `app_active` events and sends a single `opt_out` status event only.
 * - Re-enabling later in Settings → Data & Privacy reuses the same `install_id`.
 */
internal object KtorTelemetryReporter {
    const val DEFAULT_ENDPOINT = "https://api.dzhz.top/telemetry"
    private const val STORE_NAME = "telemetry"
    private const val KEY_CONSENT = "consent"
    private const val KEY_INSTALL_ID = "install_id"
    private const val KEY_LAST_DAY = "last_active_day"
    private const val KEY_PENDING = "pending_events"
    private const val CONSENT_ENABLED = "enabled"
    private const val CONSENT_DISABLED = "disabled"
    private const val EVENT_ACTIVE = "app_active"
    private const val EVENT_OPT_OUT = "opt_out"
    private const val MAX_QUEUE = 32

    private val mutex = Mutex()
    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }
    private val store by lazy { keyValueStore(STORE_NAME) }
    private val campusZone = TimeZone.of("Asia/Shanghai")

    private fun preferences(platform: KtorMobilePlatform): TelemetryPreferences = TelemetryPreferences(
        debug = false,
        preview = platform.appPreview,
        endpoint = platform.telemetryEndpoint,
    )

    private fun todayKey(nowMs: Long): String =
        Instant.fromEpochMilliseconds(nowMs).toLocalDateTime(campusZone).date.toString()

    private fun loadPending(): List<KtorTelemetryEvent> = runCatching {
        val raw = store.getString(KEY_PENDING).orEmpty()
        if (raw.isBlank()) emptyList() else json.decodeFromString<List<KtorTelemetryEvent>>(raw)
    }.getOrDefault(emptyList())

    private fun savePending(events: List<KtorTelemetryEvent>) {
        if (events.isEmpty()) store.remove(KEY_PENDING)
        else store.putStringDurably(KEY_PENDING, json.encodeToString(events.takeLast(MAX_QUEUE)))
    }

    private fun existingInstallId(): String? = store.getString(KEY_INSTALL_ID)?.takeIf { it.isNotBlank() }

    private fun getOrCreateInstallId(): String =
        existingInstallId() ?: Uuid.random().toString().also { store.putStringDurably(KEY_INSTALL_ID, it) }

    private fun consent(): String? = store.getString(KEY_CONSENT)?.takeIf {
        it == CONSENT_ENABLED || it == CONSENT_DISABLED
    }

    fun needsConsent(platform: KtorMobilePlatform): Boolean =
        preferences(platform).isAvailable && consent() == null

    suspend fun onConsentDecided(platform: KtorMobilePlatform, enabled: Boolean) {
        val endpoint = platform.telemetryEndpoint?.trim()?.trimEnd('/').orEmpty()
        if (endpoint.isEmpty()) return
        val prefs = preferences(platform)
        if (!prefs.isAvailable) return
        mutex.withLock {
            val nowMs = Clock.System.now().toEpochMilliseconds()
            val id = getOrCreateInstallId()
            store.putStringDurably(KEY_CONSENT, if (enabled) CONSENT_ENABLED else CONSENT_DISABLED)
            prefs.setOptIn(enabled)
            if (enabled) {
                val today = todayKey(nowMs)
                val event = KtorTelemetryEvent(
                    id = Uuid.random().toString(),
                    name = EVENT_ACTIVE,
                    occurredAt = Instant.fromEpochMilliseconds(nowMs).toString(),
                )
                savePending(listOf(event))
                store.putStringDurably(KEY_LAST_DAY, today)
            } else {
                val event = KtorTelemetryEvent(
                    id = Uuid.random().toString(),
                    name = EVENT_OPT_OUT,
                    occurredAt = Instant.fromEpochMilliseconds(nowMs).toString(),
                )
                savePending(listOf(event))
                store.remove(KEY_LAST_DAY)
            }
            flushLocked(platform, endpoint, id)
        }
    }

    suspend fun onOptInChanged(platform: KtorMobilePlatform, enabled: Boolean) {
        onConsentDecided(platform, enabled)
    }

    suspend fun onForeground(platform: KtorMobilePlatform) {
        val endpoint = platform.telemetryEndpoint?.trim()?.trimEnd('/').orEmpty()
        if (endpoint.isEmpty()) return
        val prefs = preferences(platform)
        if (!prefs.isAvailable) return
        mutex.withLock {
            when (consent()) {
                CONSENT_ENABLED -> {
                    if (!prefs.isEnabled) return@withLock
                    val nowMs = Clock.System.now().toEpochMilliseconds()
                    val today = todayKey(nowMs)
                    if (store.getString(KEY_LAST_DAY) != today) {
                        val event = KtorTelemetryEvent(
                            id = Uuid.random().toString(),
                            name = EVENT_ACTIVE,
                            occurredAt = Instant.fromEpochMilliseconds(nowMs).toString(),
                        )
                        savePending(loadPending() + event)
                        store.putStringDurably(KEY_LAST_DAY, today)
                    }
                    flushLocked(platform, endpoint, getOrCreateInstallId())
                }
                CONSENT_DISABLED -> {
                    val id = existingInstallId() ?: return@withLock
                    if (loadPending().any { it.name == EVENT_OPT_OUT }) {
                        flushLocked(platform, endpoint, id)
                    }
                }
                else -> Unit // No choice made yet: generate nothing and send nothing.
            }
        }
    }

    private suspend fun flushLocked(platform: KtorMobilePlatform, endpoint: String, installId: String) {
        val events = loadPending()
        if (events.isEmpty()) return
        val batch = KtorTelemetryBatch(
            schemaVersion = 1,
            platform = platform.platformTag,
            installId = installId,
            versionName = platform.appVersion,
            versionCode = platform.appVersionCode,
            channel = if (platform.appPreview) "beta" else "release",
            events = events,
        )
        val ok = try {
            withContext(Dispatchers.IO) {
                val response = ktorCampusPublicClient.post("$endpoint/v1/events") {
                    header("User-Agent", "dzhz-${platform.platformTag}-telemetry/1")
                    contentType(ContentType.Application.Json)
                    setBody(json.encodeToString(batch))
                }
                response.status.isSuccess()
            }
        } catch (cancel: CancellationException) {
            throw cancel
        } catch (_: Exception) {
            false
        }
        if (ok) {
            val sentIds = events.mapTo(HashSet()) { it.id }
            savePending(loadPending().filterNot { it.id in sentIds })
        }
    }
}

/**
 * First-run telemetry consent dialog aligned with Android:
 * - "Allow anonymous usage analytics" checkbox defaults to checked (`true`).
 * - Unchecking and tapping Continue, tapping "Not now", or dismissing outside/back ALL decline (`false`).
 */
@Composable
internal fun KtorTelemetryConsentDialog(onDecision: (Boolean) -> Unit) {
    val en = AppLocale.current == ResolvedLanguage.EN
    var allowChecked by remember { mutableStateOf(true) }
    val title = if (en) "Anonymous usage analytics" else "匿名使用统计"
    val summary = if (en) {
        "If allowed, sends a random install ID, app version, and platform once daily. Never collects student IDs, accounts, grades, schedules, or chats."
    } else {
        "允许后，每天上报一次随机安装标识、应用版本和平台。不收集学号、账号、成绩、课表和聊天内容。"
    }
    val allowLabel = if (en) "Allow anonymous usage analytics" else "允许匿名使用统计"
    val declineNote = if (en) {
        "If you uncheck or choose \"Not now\", only the random ID and your choice are sent for counting. Change anytime in Settings → Data & Privacy."
    } else {
        "取消勾选或选择「暂不开启」时，只上报随机标识和这一选择，用来统计人数。可随时在「设置 → 数据与隐私」更改。"
    }
    val confirmText = if (en) "Continue" else "继续"
    val declineText = if (en) "Not now" else "暂不开启"

    RoundDialog(
        show = true,
        title = title,
        summary = summary,
        onDismissRequest = { onDecision(false) },
    ) {
        Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable { allowChecked = !allowChecked }
                    .padding(vertical = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                AppCheckbox(checked = allowChecked, onCheckedChange = { allowChecked = it })
                Text(allowLabel, style = DzhzTheme.type.body)
            }
            Text(
                declineNote,
                style = DzhzTheme.type.note,
                color = DzhzTheme.colors.muted,
            )
            DialogButtons(
                confirm = confirmText,
                onConfirm = { onDecision(allowChecked) },
                cancel = declineText,
                onCancel = { onDecision(false) },
            )
        }
    }
}
