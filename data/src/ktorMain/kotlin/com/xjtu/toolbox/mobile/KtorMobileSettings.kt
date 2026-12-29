package com.xjtu.toolbox.mobile

import com.xjtu.toolbox.data.l10n.DataStrings
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import com.xjtu.toolbox.archive.ArchiveRowFamilies
import com.xjtu.toolbox.archive.remote.WebDavBackupPreference
import com.xjtu.toolbox.home.HomeIcons
import com.xjtu.toolbox.home.homeChannel
import com.xjtu.toolbox.main.AgentAppearancePreferences
import com.xjtu.toolbox.main.MobilePidaiPushPreferences
import com.xjtu.toolbox.nav.AppRoute
import com.xjtu.toolbox.notification.CampusWatch
import com.xjtu.toolbox.notification.ReminderState
import com.xjtu.toolbox.platform.showBriefMessage
import com.xjtu.toolbox.plugin.MobilePluginManagement
import com.xjtu.toolbox.schedule.KtorScheduleHost
import com.xjtu.toolbox.settings.AppearanceImportPreference
import com.xjtu.toolbox.settings.BulletinQuietPreference
import com.xjtu.toolbox.settings.CourseExportPreference
import com.xjtu.toolbox.settings.CourseImportPreference
import com.xjtu.toolbox.settings.DynamicSchedulePreferenceContent
import com.xjtu.toolbox.settings.FullArchiveExportPreference
import com.xjtu.toolbox.settings.FullArchiveImportPreference
import com.xjtu.toolbox.settings.LauncherPreference
import com.xjtu.toolbox.settings.LauncherShortcutEditor
import com.xjtu.toolbox.settings.LmsReminderFilterPreference
import com.xjtu.toolbox.settings.MobileBackgroundCheckPreferences
import com.xjtu.toolbox.settings.MobileCachePreference
import com.xjtu.toolbox.settings.MobileDataPrivacySection
import com.xjtu.toolbox.settings.MobileNotificationPreferences
import com.xjtu.toolbox.settings.MobileSettingsHost
import com.xjtu.toolbox.settings.MobileUpdateSection
import com.xjtu.toolbox.settings.PortablePreferenceExport
import com.xjtu.toolbox.settings.ScheduleTiming
import com.xjtu.toolbox.settings.SystemCalendarReadPreferences
import com.xjtu.toolbox.settings.mobileVersionText
import com.xjtu.toolbox.termreport.ProjectStoryBody
import com.xjtu.toolbox.ui.skin.AppSkins
import com.xjtu.toolbox.widget.ScheduleCards
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.IO
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.datetime.LocalDate

internal class KtorMobileSettingsHost(
    private val platform: KtorMobilePlatform,
    private val agent: KtorMobileAgentHandle,
    private val updates: com.xjtu.toolbox.bulletin.MobileUpdates,
    private val notices: KtorNoticeDeliveryHandle,
    override val onOpenUrl: (String) -> Unit,
    private val scheduleNotifications: KtorScheduleNotificationsHandle,
    private val plugins: KtorPluginsHandle,
    private val visitCache: suspend (Boolean) -> Long,
    private val schedule: KtorScheduleHost,
    override val onNetworkModeChanged: () -> Unit,
    private val syncWebDavSchedule: () -> Unit = {},
    private val syncPidaiSchedule: () -> Unit = {},
    private val refresh: () -> Unit,
) : MobileSettingsHost {
    override val pluginsPage: @Composable (() -> Unit) -> Unit = { onBack ->
        MobilePluginManagement(AppRoute.Plugins, plugins.host, onBack, plugins::open)
    }
    override val versionText = mobileVersionText(platform.appVersion, platform.appVersionCode, platform.appPreview)
    override val hasChannelBanner = homeChannel(platform.appVersion) != null
    override val hasSystemPalette = true
    override val serviceIcon = { route: AppRoute -> HomeIcons.of(route) }
    override val launcherShortcutPreference: @Composable () -> Unit = {
        val scope = rememberCoroutineScope()
        val lifecycle = LocalLifecycleOwner.current.lifecycle
        val candidates = remember { platform.shortcuts.candidates() }
        var supported by remember { mutableStateOf(false) }
        var editing by remember { mutableStateOf(false) }
        var selectedIds by remember { mutableStateOf(platform.shortcuts.selectedIds(candidates)) }
        LaunchedEffect(lifecycle) {
            lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) {
                val ok = platform.shortcuts.isSupported()
                supported = ok
                if (ok) {
                    val current = platform.shortcuts.selectedIds(candidates)
                    selectedIds = current
                    platform.shortcuts.sync(platform.shortcuts.toCsv(current))
                }
            }
        }
        LauncherPreference(edit = if (supported) ({ editing = true }) else null)
        if (editing && supported) {
            LauncherShortcutEditor(
                services = candidates,
                selectedIds = selectedIds.toSet(),
                onSave = { next ->
                    editing = false
                    val saved = platform.shortcuts.saveIds(next, candidates)
                    selectedIds = saved
                    scope.launch {
                        val result = platform.shortcuts.sync(platform.shortcuts.toCsv(saved))
                        if (result == "ok") showBriefMessage(DataStrings.current.ktorMobileSettingsHomeScreenShortcutsUpdated)
                        else if (result != "unsupported") showBriefMessage(DataStrings.current.ktorMobileSettingsShortcutSyncFailedRetryNext)
                    }
                },
                onDismiss = { editing = false },
            )
        }
    }
    override val noticeSection: @Composable () -> Unit = {
        val scope = rememberCoroutineScope()
        val supported = scheduleNotifications.access != "unsupported"
        val quietEnabled by platform.notifications.bulletinQuietChanges.collectAsState()
        val subscriptions by notices.subscriptions.collectAsState()
        val checks by notices.campus.switches.collectAsState()
        MobileNotificationPreferences(
            state = notices.watchState,
            configured = { agent.loadConfig().isConfigured },
            labelsUseIdentity = false,
            onApply = notices::apply,
            permissionLauncher = { result ->
                val request: () -> Unit = { scope.launch { notices.requestPermission(result) } }
                request
            },
            dynamicSchedule = {
                DynamicSchedulePreferenceContent(
                    controls = scheduleNotifications.controls,
                    canPost = scheduleNotifications.access == "enabled",
                    requestPermission = { finish ->
                        scope.launch {
                            finish(scheduleNotifications.requestPermission())
                        }.invokeOnCompletion { if (it != null) finish(null) }
                    },
                    openNotificationSettings = { scope.launch { scheduleNotifications.openSettings() } },
                    timing = if (supported) ScheduleTiming.PROXY else ScheduleTiming.FOREGROUND,
                    available = supported,
                    bulletinQuiet = BulletinQuietPreference(
                        checked = quietEnabled,
                        available = supported,
                        onCheckedChange = platform.notifications::setBulletinQuietEnabled,
                        openSceneSettings = { scope.launch { scheduleNotifications.openSceneSettings() } },
                    ),
                )
            },
            calendar = { SystemCalendarReadPreferences(platform.calendar.readHost) },
            subscribed = subscriptions::contains,
            subscribe = notices::subscribe,
            backgroundChecks = { launcher ->
                MobileBackgroundCheckPreferences(
                    ready = checks != null && CampusWatch.eligible(agent.accountId),
                    restoresPermissionResult = false,
                    checked = { kind -> checks?.contains(kind) == true },
                    permissionLauncher = launcher,
                    onCheckedChange = { kind, enabled ->
                        scope.launch { notices.campus.reconcile(kind, enabled) }
                    },
                    afterLmsDue = {
                        val reminders = remember { ReminderState() }
                        LmsReminderFilterPreference(read = { reminders.filterCompletedLms }) {
                            reminders.filterCompletedLms = it
                        }
                    },
                )
            },
        )
    }
    override var appearanceRevision by mutableStateOf(0)
        private set
    override val dataPrivacySection: @Composable () -> Unit = {
        MobileDataPrivacySection(
            archive = {
                AppearanceImportPreference(this, agent.captureSession(), platform::pickZipText) {
                    AppSkins.reload()
                    appearanceRevision++
                    refresh()
                }
                PortablePreferenceExport(
                    "harmony", platform.appVersion, agent.captureSession(), platform::saveZip,
                )
                FullArchiveExportPreference(
                    current = agent.captureSession(),
                    save = platform::saveZip,
                    prepare = platform.archive::buildSettingsArchiveZip,
                )
                val archiveSession = agent.captureSession()
                FullArchiveImportPreference(
                    current = archiveSession,
                    pick = platform.archive::pickArchiveEntries,
                    ledger = platform.archive.importLedger(),
                    skippedRowFamilies = setOf(ArchiveRowFamilies.Family.DOWNLOAD_TASKS),
                    skipCredentialStores = true,
                    targetOf = { manifest -> platform.archive.importTarget(manifest, archiveSession) },
                ) {
                    AppSkins.reload()
                    appearanceRevision++
                    schedule.onScheduleSynced()
                    refresh()
                }
                val remoteScope = rememberCoroutineScope()
                val remoteHost = remember(archiveSession) {
                    platform.archive.createRemoteBackupHost(
                        allowCredentials = false,
                        onScheduleChanged = syncWebDavSchedule,
                    )
                }
                WebDavBackupPreference(remoteHost, remoteScope) {
                    AppSkins.reload()
                    appearanceRevision++
                    schedule.onScheduleSynced()
                    refresh()
                }
                CourseExportPreference(
                    schedule.accountId, accountType.name, schedule.customCourses, schedule.captureSession(),
                    "harmony", platform.appVersion, platform::saveZip,
                )
                CourseImportPreference(
                    schedule.accountId, schedule.customCourses, schedule.captureSession(),
                    platform::pickZipText, schedule::onScheduleSynced,
                )
            },
            cacheAndDiagnostics = {
                key(visitCache) {
                    MobileCachePreference(
                        visit = { clear -> withContext(Dispatchers.IO) { visitCache(clear) } },
                        refresh = { platform.refreshWidgets("") },
                    )
                }
            },
            readExamPlace = { ScheduleCards.showExamPlace() },
            writeExamPlace = {
                ScheduleCards.setShowExamPlace(it)
                platform.refreshWidgets("schedule")
            },
        )
    }
    override val updateSection: @Composable () -> Unit = {
        MobileUpdateSection(updates)
    }
    override val projectStoryPage: @Composable () -> Unit = {
        val installed by produceState<LocalDate?>(null) { value = platform.report.loadInstallDate() }
        ProjectStoryBody(onOpenUrl, installed) { platform.report.loadProjectStory(refresh = true) }
    }
    override val agentPage: @Composable (() -> Unit) -> Unit = {
        com.xjtu.toolbox.agent.AgentSettingsStandalone(
            agent.host,
            it,
            appearanceSection = {
                AgentAppearancePreferences(
                    agent.host,
                    pushPreferences = {
                        MobilePidaiPushPreferences(
                            onScheduleSync = { syncPidaiSchedule() },
                        )
                    },
                )
            },
        )
    }
    override fun onAppearanceChanged() = refresh()
}
