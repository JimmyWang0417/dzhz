package com.xjtu.toolbox.harmony

import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.ImageBitmap
import androidx.lifecycle.Lifecycle
import com.xjtu.toolbox.account.KtorAccounts
import com.xjtu.toolbox.account.PROFILE_AVATAR_DECODE_EDGE
import com.xjtu.toolbox.account.ProfileCustomAvatar
import com.xjtu.toolbox.agent.AcademicQueries
import com.xjtu.toolbox.agent.AgentConfig
import com.xjtu.toolbox.agent.AgentForward
import com.xjtu.toolbox.agent.AgentHost
import com.xjtu.toolbox.agent.AgentMemory
import com.xjtu.toolbox.agent.AgentMfaRequest
import com.xjtu.toolbox.agent.AgentViewModel
import com.xjtu.toolbox.agent.SpeechCapture
import com.xjtu.toolbox.agent.SpeechPermission
import com.xjtu.toolbox.archive.ArchiveImportLedger
import com.xjtu.toolbox.archive.ArchiveImportTarget
import com.xjtu.toolbox.archive.ArchiveManifest
import com.xjtu.toolbox.archive.buildPhoneSettingsArchiveZip
import com.xjtu.toolbox.archive.phoneArchiveImportLedger
import com.xjtu.toolbox.archive.phoneArchiveImportTarget
import com.xjtu.toolbox.archive.pickPhoneArchiveEntries
import com.xjtu.toolbox.archive.remote.RemoteBackupHost
import com.xjtu.toolbox.auth.AccountType
import com.xjtu.toolbox.auth.casSha256
import com.xjtu.toolbox.bulletin.MobileUpdates
import com.xjtu.toolbox.calendar.CalendarImageSaveResult
import com.xjtu.toolbox.calendar.CalendarImageSource
import com.xjtu.toolbox.calendar.SchoolCalendarImage
import com.xjtu.toolbox.calendar.SchoolCalendarSource
import com.xjtu.toolbox.card.KtorCampusCard
import com.xjtu.toolbox.card.MealReportExport
import com.xjtu.toolbox.community.CommunityActivityKind
import com.xjtu.toolbox.dzpz.TranscriptSaveSink
import com.xjtu.toolbox.emptyroom.SeatReminderRequest
import com.xjtu.toolbox.feedback.AppFeedbackSource
import com.xjtu.toolbox.feedback.FeedbackDeviceInfo
import com.xjtu.toolbox.feedback.FeedbackSource
import com.xjtu.toolbox.game.MergeDisplay
import com.xjtu.toolbox.game.OhosGameAudio
import com.xjtu.toolbox.game.merge.MergeGameSession
import com.xjtu.toolbox.game.onMergeRendererLost as mergeRendererLost
import com.xjtu.toolbox.home.AppService
import com.xjtu.toolbox.home.CachedHomeStat
import com.xjtu.toolbox.home.HomeStat
import com.xjtu.toolbox.home.PublicHomeCards
import com.xjtu.toolbox.inbox.InboxStore
import com.xjtu.toolbox.jiaocai1.Jiaocai1PageDisk
import com.xjtu.toolbox.jiaocai1.Jiaocai1ShelfRecord
import com.xjtu.toolbox.jiaocai1.Jiaocai1ShelfStore
import com.xjtu.toolbox.jiaocai1.LocalPdfBookStore
import com.xjtu.toolbox.library.LibraryBookingTimer
import com.xjtu.toolbox.library.LibrarySeatFact
import com.xjtu.toolbox.library.MyBookingInfo
import com.xjtu.toolbox.library.QuietSeatRefreshTarget
import com.xjtu.toolbox.lms.KtorLmsFileDelegate
import com.xjtu.toolbox.lms.KtorLmsIdentity
import com.xjtu.toolbox.lms.KtorLmsReplayDelegate
import com.xjtu.toolbox.lms.LmsActivity
import com.xjtu.toolbox.main.MobileEmbeddedBrowserPage
import com.xjtu.toolbox.media.DownloadDirInfo
import com.xjtu.toolbox.media.DownloadManager
import com.xjtu.toolbox.media.DownloadTask
import com.xjtu.toolbox.media.ExportedFileHistory
import com.xjtu.toolbox.media.VideoPlayRequest
import com.xjtu.toolbox.media.VideoPlayerHost
import com.xjtu.toolbox.mobile.KtorAgentDocReader
import com.xjtu.toolbox.mobile.KtorAgentDocResult
import com.xjtu.toolbox.mobile.KtorArchiveBridge
import com.xjtu.toolbox.mobile.KtorBleTransportHandle
import com.xjtu.toolbox.mobile.KtorBrowserBridge
import com.xjtu.toolbox.mobile.KtorBrowserOpenSpec
import com.xjtu.toolbox.mobile.KtorCalendarBridge
import com.xjtu.toolbox.mobile.KtorCampusSwitchesHandle
import com.xjtu.toolbox.mobile.KtorGameBridge
import com.xjtu.toolbox.mobile.KtorGameSurfaceHandle
import com.xjtu.toolbox.mobile.KtorLaunchIntent
import com.xjtu.toolbox.mobile.KtorMediaBridge
import com.xjtu.toolbox.mobile.KtorMobileAgentHandle
import com.xjtu.toolbox.mobile.KtorMobilePlatform
import com.xjtu.toolbox.mobile.KtorNoticeDeliveryHandle
import com.xjtu.toolbox.mobile.KtorNotificationsBridge
import com.xjtu.toolbox.mobile.KtorPluginsHandle
import com.xjtu.toolbox.mobile.KtorProfileAvatarHandle
import com.xjtu.toolbox.mobile.KtorProfileBridge
import com.xjtu.toolbox.mobile.KtorReplayDownloadsHandle
import com.xjtu.toolbox.mobile.KtorReportArchivesHandle
import com.xjtu.toolbox.mobile.KtorReportBridge
import com.xjtu.toolbox.mobile.KtorScheduleNotificationsHandle
import com.xjtu.toolbox.mobile.KtorShortcutsBridge
import com.xjtu.toolbox.mobile.KtorStudyHostHandle
import com.xjtu.toolbox.mobile.KtorTextbooksBridge
import com.xjtu.toolbox.mobile.KtorVoiceBridge
import com.xjtu.toolbox.nav.AppRoute
import com.xjtu.toolbox.notification.DynamicScheduleNotice
import com.xjtu.toolbox.notification.LmsNoticeAckState
import com.xjtu.toolbox.notification.LmsNoticeHandoff
import com.xjtu.toolbox.notification.NoticeWatchState
import com.xjtu.toolbox.notification.ReminderKind
import com.xjtu.toolbox.platform.AlbumHandoff
import com.xjtu.toolbox.platform.BleGatt
import com.xjtu.toolbox.platform.withFreshSnapshot
import com.xjtu.toolbox.plugin.MobilePluginHost
import com.xjtu.toolbox.plugin.PluginArchiveStore
import com.xjtu.toolbox.plugin.VerifiedWebUiScript
import com.xjtu.toolbox.profile.DeviceVerificationResult
import com.xjtu.toolbox.qrlogin.QrCamera
import com.xjtu.toolbox.schedule.CourseItem
import com.xjtu.toolbox.schedule.ExamItem
import com.xjtu.toolbox.schedule.KtorScheduleHost
import com.xjtu.toolbox.schedule.SystemCalendarEvent
import com.xjtu.toolbox.schedule.SystemCalendarPreferences
import com.xjtu.toolbox.schedule.SystemCalendarWriter
import com.xjtu.toolbox.settings.CalendarReadHost
import com.xjtu.toolbox.settings.DynamicScheduleControls
import com.xjtu.toolbox.settings.IcsPicker
import com.xjtu.toolbox.sports.MobileSportsRunController
import com.xjtu.toolbox.sports.SportsRunThemeColors
import com.xjtu.toolbox.termreport.MusicOutput
import com.xjtu.toolbox.termreport.ProjectStory
import com.xjtu.toolbox.termreport.ReportPageEnv
import com.xjtu.toolbox.termreport.ReportViewerSurface
import com.xjtu.toolbox.termreport.TermReportCalendar
import com.xjtu.toolbox.webvpn.WebVpnCodec
import com.xjtu.toolbox.zyxf.HarmonyStudyHost
import com.xjtu.toolbox.zyxf.ZyxfBrowseHost
import kotlin.time.Instant
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.datetime.LocalDate

private class HarmonyEmbeddedBrowserAdapter(
    private val page: PhoneBrowser,
    private val lmsIdentity: KtorLmsIdentity,
    override val parent: MobileEmbeddedBrowserPage?,
) : MobileEmbeddedBrowserPage {
    val raw: PhoneBrowser get() = page
    override val url: String get() = page.url
    override val title: String get() = page.title
    override val progress: Float? get() = page.progress
    override val desktop: Boolean get() = page.desktop
    override val siteDark: Boolean get() = page.siteDark
    override val canUseVpn: Boolean get() = page.canUseVpn
    override val publicEntry: String? get() = page.publicEntry
    override var menuOpen: Boolean
        get() = page.menuOpen
        set(value) { page.menuOpen = value }
    override val failure: String? get() = page.failure
    override var bounds: Rect
        get() = page.bounds
        set(value) { page.bounds = value }
    override val attempt: Int get() = page.attempt
    override val requestedLink: String? get() = page.requestedLink
    override val actionLocation: String get() = page.actionLocation

    override fun current(): Boolean = page.current()
    override suspend fun show(): Boolean = page.show(lmsIdentity)
    override fun takeLink(): String? = page.takeLink()
    override fun updateArea(darkTheme: Boolean) = page.updateArea(darkTheme)
    override fun actionUrl(vpn: WebVpnCodec): String? = page.actionUrl(vpn)
    override fun shareTitle(url: String): String = page.shareTitle(url)
    override fun retry() = page.retry()
    override fun toggleDesktop() = page.toggleDesktop()
    override fun toggleDark() = page.toggleDark()
}

private class HarmonySportsRunController(
    private val run: RunWindow,
    private val page: PhoneBrowser,
) : MobileSportsRunController {
    override val running: Boolean get() = run.running
    override val failure: String? get() = page.failure
    override val pendingLeave: (() -> Unit)? get() = page.pendingLeave
    override val attempt: Int get() = page.attempt
    override var bounds: Rect
        get() = page.bounds
        set(value) { page.bounds = value }
    override var darkCover: Boolean
        get() = page.darkCover
        set(value) { page.darkCover = value }
    override var bgLocationBridge: Boolean
        get() = page.bgLocationBridge
        set(value) { page.bgLocationBridge = value }

    override suspend fun show(): Boolean = page.show()
    override fun updateArea(dark: Boolean) = page.updateArea(dark)
    override fun syncPageScript() = page.syncPageScript()
    override fun guardedBack() = page.guardedBack()
    override fun retry() = page.retry()
    override fun dismissLeave() = page.dismissLeave()
    override fun confirmLeave() = page.confirmLeave()
    override fun leave() = run.leave()
}

private class HarmonyAgentHandle(private val agent: PhoneAgent) : KtorMobileAgentHandle {
    val raw: PhoneAgent get() = agent
    override val host: AgentHost get() = agent
    override val accountId: String get() = agent.accountId
    override var greetingName: String
        get() = agent.greetingName
        set(value) { agent.greetingName = value }
    override var onPidaiTasksChanged: (() -> Unit)?
        get() = agent.onPidaiTasksChanged
        set(value) { agent.onPidaiTasksChanged = value }
    override var termWeekProvider: (() -> Int?)?
        get() = agent.termWeekProvider
        set(value) { agent.termWeekProvider = value }
    override var loginKeyValue: String
        get() = agent.loginKeyValue
        set(value) { agent.loginKeyValue = value }
    override var mfaSource: Flow<AgentMfaRequest?>?
        get() = agent.mfaSource
        set(value) { agent.mfaSource = value }
    override var academicQueries: AcademicQueries?
        get() = agent.academicQueries
        set(value) { agent.academicQueries = value }

    override fun isCurrentAccount(): Boolean = agent.isCurrentAccount()
    override fun captureSession(): () -> Boolean = agent.captureSession()
    override fun loadConfig(): AgentConfig = agent.loadConfig()
    override fun voiceAvailable(config: AgentConfig): Boolean = agent.voiceAvailable(config)
    override fun memory(): AgentMemory = agent.memory()
    override fun imageDataUri(path: String): String? = agent.imageDataUri(path)
    override fun receiveSharedText(text: String): Boolean = agent.receiveSharedText(text)
    override suspend fun receiveShared(text: String, images: List<ByteArray>): Boolean =
        agent.receiveShared(text, images)
    override suspend fun pickImages(room: Int, onPicked: (List<String>) -> Unit) =
        agent.pickImages(room, onPicked)
    override fun createSession(): AgentViewModel = agent.createSession()
    override fun newDocReader(): KtorAgentDocReader {
        val reader = HarmonyAgentDocReader(config = agent::loadConfig, current = agent::isCurrentAccount)
        return object : KtorAgentDocReader {
            override suspend fun read(
                name: String, bytes: ByteArray, pages: String?, mode: String, textOffset: Int, query: String?,
            ): KtorAgentDocResult {
                val doc = reader.read(name, bytes, pages, mode, textOffset, query)
                return KtorAgentDocResult(doc.text, doc.images)
            }
        }
    }
}

internal object HarmonyMobilePlatform : KtorMobilePlatform {
    private val lmsNoticeAckState = LmsNoticeAckState()

    override val appVersion: String = PHONE_VERSION
    override val appVersionCode: Int = PHONE_CODE
    override val appPreview: Boolean = PHONE_PREVIEW
    override val marketChannelEnabled: Boolean = APPGALLERY_CHANNEL
    override val accounts: KtorAccounts get() = mobileAccounts
    override val qrCamera: QrCamera get() = phoneQrCamera

    override val voice: KtorVoiceBridge = object : KtorVoiceBridge {
        override suspend fun requestMicrophonePermission(): SpeechPermission = microphonePermission()
        override val systemSpeechCapture: SpeechCapture get() = com.xjtu.toolbox.harmony.systemSpeechCapture
        override suspend fun transcribeSpeech(apiKey: String, wav: ByteArray): Result<String> =
            com.xjtu.toolbox.harmony.transcribeSpeech(apiKey, wav)
        override suspend fun transcribeOffline(wav: ByteArray): Result<String> =
            com.xjtu.toolbox.harmony.transcribeOffline(wav)
    }

    override val shortcuts: KtorShortcutsBridge = object : KtorShortcutsBridge {
        override fun candidates(): List<AppService> = LauncherShortcutPreferences.candidates()
        override fun resolveUri(uri: String): AppRoute? =
            uri.takeIf { it.startsWith("xjtu://") }
                ?.let { raw -> candidates().firstOrNull { it.route.id == raw.removePrefix("xjtu://") }?.route }
        override fun selectedIds(catalog: List<AppService>): List<String> =
            LauncherShortcutPreferences.selectedIds(catalog = catalog)
        override fun saveIds(ids: List<String>, catalog: List<AppService>): List<String> =
            LauncherShortcutPreferences.saveIds(ids, catalog = catalog)
        override fun toCsv(ids: List<String>): String = LauncherShortcutPreferences.toShortcutIdsCsv(ids)
        override suspend fun isSupported(): Boolean = try {
            Host.call("shortcutsSupported", "") == "1"
        } catch (_: HostError) {
            false
        }
        override suspend fun sync(csv: String): String = try {
            Host.call("shortcutsSync", csv)
        } catch (_: HostError) {
            "error"
        }
    }

    override val browser: KtorBrowserBridge = object : KtorBrowserBridge {
        override fun openPage(spec: KtorBrowserOpenSpec, lmsIdentity: KtorLmsIdentity): MobileEmbeddedBrowserPage {
            val rawParent = (spec.parent as? HarmonyEmbeddedBrowserAdapter)?.raw
            val rect = spec.originRect?.let {
                OverlayOriginRect(it.x, it.y, it.width, it.height, it.cornerPx).sanitized()
            }
            val page = PhoneBrowser(
                startUrl = spec.startUrl,
                thenUrl = spec.thenUrl,
                staticLink = spec.staticLink,
                epoch = spec.epoch,
                accountId = spec.accountId,
                target = spec.target,
                plugin = spec.plugin,
                pluginVisible = spec.pluginVisible,
                handoff = spec.handoff,
                parentPage = rawParent,
                publicEntry = spec.publicEntry,
                followLinks = spec.followLinks,
                originRect = rect,
                pluginCookieHosts = spec.pluginCookieHosts,
                canContinue = spec.canContinue,
            )
            return HarmonyEmbeddedBrowserAdapter(page, lmsIdentity, spec.parent)
        }

        override fun createSportsRunController(
            entry: String,
            epoch: Long,
            accountId: String,
            webUi: VerifiedWebUiScript?,
            themeSnapshot: () -> SportsRunThemeColors,
            onClose: (Boolean) -> Unit,
        ): MobileSportsRunController {
            val run = RunWindow(mobileAccounts, epoch, accountId, onClose)
            val page = PhoneBrowser(
                entry, "", true, epoch, accountId,
                runWindow = run,
                pageScript = webUi?.let { ext ->
                    { url ->
                        val t = themeSnapshot()
                        ext.buildInvocation(url, t.bgArgb, t.fgArgb, t.primaryArgb, t.dark)
                    }
                },
            )
            return HarmonySportsRunController(run, page)
        }
    }

    override val game: KtorGameBridge = object : KtorGameBridge {
        override fun setAudioForeground(active: Boolean) = OhosGameAudio.foreground(active)
        override fun createBleGatt(): KtorBleTransportHandle {
            val transport = OhosBleGatt()
            return object : KtorBleTransportHandle {
                override val gatt: BleGatt get() = transport
                override suspend fun requestPermission(): Boolean = transport.requestPermission()
                override fun close() = transport.close()
            }
        }
        override fun createNearLink(): KtorBleTransportHandle {
            val transport = OhosNearLink()
            return object : KtorBleTransportHandle {
                override val gatt: BleGatt get() = transport
                override suspend fun requestPermission(): Boolean = transport.requestPermission()
                override fun close() = transport.close()
            }
        }
        override suspend fun hopLandmarks(): List<ImageBitmap> = com.xjtu.toolbox.harmony.hopLandmarks()
        override fun createSurface(session: MergeGameSession, onLost: () -> Unit): KtorGameSurfaceHandle {
            val surface = GameSurface(session, onLost)
            return object : KtorGameSurfaceHandle {
                override fun display(bounds: Rect, state: MergeDisplay) = surface.display(bounds, state)
                override fun close() = surface.close()
            }
        }
        override fun onMergeRendererLost(onBack: () -> Unit) = mergeRendererLost(onBack)
    }

    override val media: KtorMediaBridge = object : KtorMediaBridge {
        override fun createVideoPlayer(allowLocalReplay: (String) -> Boolean, ownsAccount: () -> Boolean): VideoPlayerHost =
            HarmonyVideoPlayer(allowLocalReplay = allowLocalReplay, ownsAccount = ownsAccount)
        override fun createStudyHost(epoch: Long, accountId: String?, scope: CoroutineScope): KtorStudyHostHandle {
            val study = HarmonyStudyHost(epoch, accountId, scope)
            return object : KtorStudyHostHandle {
                override val host: ZyxfBrowseHost get() = study
                override val files: ExportedFileHistory get() = study.files
                override fun isCurrent(): Boolean = study.isCurrent()
                override suspend fun saveZyxfFile(fileId: Int): String? = study.saver.save(fileId)
            }
        }
        override fun createLmsFiles(epoch: Long, accountId: String, files: ExportedFileHistory): KtorLmsFileDelegate =
            HarmonyLmsFiles(mobileAccounts, epoch, accountId, files)
        override fun createReplayDownloads(
            epoch: Long,
            accountId: String,
            scope: CoroutineScope,
            freshDetail: suspend (Int) -> LmsActivity,
        ): KtorReplayDownloadsHandle {
            val downloads = HarmonyReplayDownloads(mobileAccounts, epoch, accountId, scope, freshDetail)
            return object : KtorReplayDownloadsHandle {
                override val delegate: KtorLmsReplayDelegate get() = downloads
                override val manager: DownloadManager get() = downloads.manager
                override fun canPlayLocal(uri: String): Boolean = downloads.canPlayLocal(uri)
                override fun playback(task: DownloadTask): VideoPlayRequest? = downloads.playback(task)
            }
        }
        override fun downloadDirInfo(hasReplayDirectory: Boolean): DownloadDirInfo =
            harmonyDownloadDirInfo(hasReplayDirectory)
        override fun mealReportExport(isCurrent: () -> Boolean): MealReportExport =
            harmonyMealReportExport(isCurrent)
        override fun transcriptSaver(
            epoch: Long, accountId: String?, scope: CoroutineScope, files: ExportedFileHistory,
        ): TranscriptSaveSink = HarmonyTranscriptSaver(epoch, accountId, scope, files)
    }

    override val report: KtorReportBridge = object : KtorReportBridge {
        override suspend fun loadInstallDate(): LocalDate? = com.xjtu.toolbox.harmony.loadInstallDate()
        override suspend fun loadLogoDataUri(): String? = loadReportLogo()
        override suspend fun loadProjectStory(refresh: Boolean): ProjectStory? =
            com.xjtu.toolbox.harmony.loadProjectStory(refresh)
        override suspend fun publicRedirect(url: String): Pair<Int, String?> =
            com.xjtu.toolbox.harmony.publicRedirect(url)
        override fun createArchives(
            accountId: String?,
            calendarSource: SchoolCalendarSource,
            isCurrent: () -> Boolean,
        ): KtorReportArchivesHandle =
            HarmonyReportArchivesHandle(PhoneReportArchives(accountId, calendarSource, isCurrent))
        override fun createEnvironment(
            accountId: String?,
            accountType: AccountType,
            schedule: KtorScheduleHost,
            card: KtorCampusCard,
            epoch: Long,
            archives: KtorReportArchivesHandle,
            installedAt: () -> LocalDate?,
        ): ReportPageEnv {
            val unwrapped = (archives as HarmonyReportArchivesHandle).raw
            return HarmonyReportEnvironment(
                accountId, accountType, schedule, card, mobileAccounts, epoch, unwrapped, installedAt,
            )
        }
        override fun createViewer(scope: CoroutineScope, isCurrent: () -> Boolean): ReportViewerSurface =
            HarmonyReportViewer(scope, isCurrent)
        override fun createMusicOutput(isCurrent: () -> Boolean): MusicOutput = HarmonyMusicOutput(isCurrent)
    }

    private class HarmonyReportArchivesHandle(val raw: PhoneReportArchives) : KtorReportArchivesHandle {
        override val calendar: TermReportCalendar get() = raw.calendar
        override suspend fun cachedHomeStat(now: Long): CachedHomeStat? = raw.cachedHomeStat(now)
        override suspend fun homeStat(): HomeStat? = raw.homeStat()
    }

    override val textbooks: KtorTextbooksBridge = object : KtorTextbooksBridge {
        override val shelf: Jiaocai1ShelfStore get() = textbookShelf
        override fun createLocalPdfStore(): LocalPdfBookStore = HarmonyLocalPdfStore()
        override suspend fun importLocalPdf(shelf: Jiaocai1ShelfStore): Jiaocai1ShelfRecord? =
            com.xjtu.toolbox.harmony.importLocalPdf(shelf)
        override fun disk(accountId: String): Jiaocai1PageDisk = textbookDisk(accountId)
        override fun partition(accountId: String): String = textbookPartition(accountId)
        override val textbookPageCacheDir: String = TEXTBOOK_PAGE_CACHE
        override val pageTempPrefix: String = PAGE_TEMP_PREFIX
    }

    override val calendar: KtorCalendarBridge = object : KtorCalendarBridge {
        override val readHost: CalendarReadHost get() = PhoneCalendar
        override val changes: StateFlow<Long> get() = PhoneCalendar.changes
        override val preferences: SystemCalendarPreferences get() = PhoneCalendar.preferences
        override val supportsAgentCalendar: Boolean get() = PhoneCalendar.supportsAgentCalendar
        override val images: CalendarImageSource get() = PhoneCalendarImages
        override fun icsPicker(onLoaded: (String) -> Unit): IcsPicker = phoneIcsPicker(onLoaded)
        override fun createWriter(isCurrent: () -> Boolean): SystemCalendarWriter = PhoneCalendarWriter(isCurrent)
        override suspend fun openEvent(event: SystemCalendarEvent, isCurrent: () -> Boolean): Boolean =
            PhoneCalendarWriter(isCurrent).openEvent(event)
        override suspend fun shareIcs(content: String, fileName: String, enqueueWith: ((() -> Unit) -> Unit)?): Boolean =
            Host.call("shareIcs", content, fileName, enqueueWith = enqueueWith) == "shown"
        override suspend fun readScope(): String? = PhoneCalendar.readScope()
        override suspend fun events(from: Instant, to: Instant, accountNamespace: String?): List<SystemCalendarEvent> =
            PhoneCalendar.events(from, to, accountNamespace)
        override fun bumpChanges() { PhoneCalendar.changes.value++ }
        override suspend fun exportCalendarImage(
            image: SchoolCalendarImage, bytes: ByteArray, files: ExportedFileHistory, isCurrent: () -> Boolean,
        ): CalendarImageSaveResult = com.xjtu.toolbox.harmony.exportCalendarImage(image, bytes, files, isCurrent)
    }

    override val notifications: KtorNotificationsBridge = object : KtorNotificationsBridge {
        override fun createScheduleNotifications(): KtorScheduleNotificationsHandle {
            val delegate = ScheduleNotifications()
            return object : KtorScheduleNotificationsHandle {
                override val settingsRevision: Long get() = delegate.settingsRevision
                override val controls: DynamicScheduleControls get() = delegate.controls
                override val access: String get() = delegate.access
                override suspend fun refreshAccess(): Boolean = delegate.refreshAccess()
                override suspend fun requestPermission(): Boolean? = delegate.requestPermission()
                override suspend fun show(
                    notice: DynamicScheduleNotice?, clickUri: String, current: (() -> Boolean)?,
                ) = delegate.show(notice, clickUri, current)
                override suspend fun openSettings() = delegate.openSettings()
                override suspend fun openSceneSettings() = delegate.openSceneSettings()
                override suspend fun syncProxyRemindersFromSchedule(
                    courses: List<CourseItem>,
                    termStart: LocalDate?,
                    exams: List<ExamItem>,
                    holidays: Set<LocalDate>,
                    nowMs: Long,
                    enabled: Boolean,
                    current: () -> Boolean,
                ) {
                    val events = if (!enabled) emptyList() else {
                        ScheduleProxyReminderPlan.eventsFromSchedule(
                            courses = courses,
                            termStart = termStart,
                            exams = exams,
                            holidays = holidays,
                            nowMs = nowMs,
                            digest = { casSha256(it.encodeToByteArray()).toHexString().lowercase() },
                        )
                    }
                    delegate.syncProxyReminders(events, nowMs, enabled, current)
                }
            }
        }

        override fun createNoticeDelivery(agent: KtorMobileAgentHandle, scope: CoroutineScope): KtorNoticeDeliveryHandle {
            val rawAgent = (agent as HarmonyAgentHandle).raw
            val delivery = NoticeDelivery(rawAgent, scope)
            return object : KtorNoticeDeliveryHandle {
                val raw: NoticeDelivery get() = delivery
                override val campus: KtorCampusSwitchesHandle = object : KtorCampusSwitchesHandle {
                    override val switches: StateFlow<Set<ReminderKind>?> get() = delivery.campus.switches
                    override suspend fun reconcile(kind: ReminderKind?, enabled: Boolean?) {
                        if (kind == null || enabled == null) delivery.campus.reconcile()
                        else delivery.campus.reconcile(kind, enabled)
                    }
                }
                override val subscriptions: StateFlow<Set<CommunityActivityKind>> get() = delivery.subscriptions
                override val watchState: NoticeWatchState get() = NoticeWatchBinding.state
                override suspend fun observeCommunity() = delivery.observeCommunity()
                override suspend fun schedule(report: Boolean) = delivery.schedule(report)
                override fun apply(enabled: Boolean) = delivery.apply(enabled)
                override suspend fun requestPermission(result: (Boolean) -> Unit) = delivery.requestPermission(result)
                override fun subscribe(kind: CommunityActivityKind, enabled: Boolean) = delivery.subscribe(kind, enabled)
                override fun handleIntent(text: String, open: (AppRoute) -> Unit, forwardToAgent: (AgentForward) -> Unit): Boolean =
                    delivery.handle(text, open, forwardToAgent)
                override suspend fun refreshHomeNotices(
                    owner: String?, cards: PublicHomeCards, isCurrent: () -> Boolean,
                ): HomeStat? = cards.notices(NoticeWatchBinding.enabled, NoticeWatchBinding::cached) {
                    NoticeWatchBinding.refresh(owner?.ifEmpty { null }, isCurrent, delivery)
                }
            }
        }

        override suspend fun bindLocalReminders(lifecycle: Lifecycle, epoch: Long, accountId: String?) =
            com.xjtu.toolbox.harmony.bindLocalReminders(lifecycle, epoch, accountId)
        override fun installStudySeatHooks() = com.xjtu.toolbox.harmony.installStudySeatHooks()
        override fun clearStudySeatHooks() = com.xjtu.toolbox.harmony.clearStudySeatHooks()
        override fun seatReminderRequest(scope: CoroutineScope, isCurrent: () -> Boolean): SeatReminderRequest =
            phoneSeatReminderRequest(scope, isCurrent)
        override val bulletinQuietChanges: StateFlow<Boolean> get() = com.xjtu.toolbox.harmony.bulletinQuietChanges
        override fun bulletinQuietEnabled(): Boolean = com.xjtu.toolbox.harmony.bulletinQuietEnabled()
        override fun setBulletinQuietEnabled(enabled: Boolean) = com.xjtu.toolbox.harmony.setBulletinQuietEnabled(enabled)
        override fun claimQuietSeatRefresh(owner: String, now: Instant): QuietSeatRefreshTarget? =
            com.xjtu.toolbox.harmony.claimQuietSeatRefresh(owner, now)?.let {
                QuietSeatRefreshTarget(it.at, it.seat)
            }
        override fun updateSeatCard(
            owner: String?, booking: MyBookingInfo?, expectedSeat: LibrarySeatFact?,
        ): (suspend (() -> Boolean) -> Unit)? =
            com.xjtu.toolbox.harmony.updateSeatCard(owner, booking, expectedSeat)?.let { reg ->
                { isCurrent -> reg.submit(isCurrent) }
            }
        override fun confirmQuietSeatAtDesk(owner: String?, booking: MyBookingInfo, confirmedAtMs: Long) =
            com.xjtu.toolbox.harmony.confirmQuietSeatAtDesk(owner, booking, confirmedAtMs)
        override fun loadLibraryTimer(owner: String?): LibraryBookingTimer? =
            com.xjtu.toolbox.harmony.loadLibraryTimer(owner)
        override fun saveLibraryTimer(owner: String?, timer: LibraryBookingTimer?) =
            com.xjtu.toolbox.harmony.saveLibraryTimer(owner, timer)
        override fun readSmartSeatFact(owner: String): String? {
            val prefs = smartPrefs(owner)
            return prefs.withFreshSnapshot { prefs.getString("seat") }
        }
        override fun publishAttendancePartition(accountId: String, accountType: AccountType) =
            com.xjtu.toolbox.harmony.publishAttendancePartition(accountId, accountType)
        override suspend fun syncWebDavDeferredSchedule(accountId: String?, isCurrent: () -> Boolean) {
            com.xjtu.toolbox.harmony.syncWebDavDeferredSchedule(accountId, isCurrent)
        }
        override suspend fun syncPidaiDeferredSchedule(accountId: String, isCurrent: () -> Boolean) {
            com.xjtu.toolbox.harmony.syncPidaiDeferredSchedule(accountId, isCurrent)
        }
        override fun onLmsNoticeAcknowledged(route: AppRoute.Lms, owner: String, ids: List<String>) {
            InboxStore.markRead(ids, owner)
        }
        override fun consumeLmsNoticeToken(uri: String, owner: String?): Pair<AppRoute.Lms, List<String>>? {
            val token = LmsNoticeHandoff.tokenFromUri(uri) ?: return null
            val target = LmsNoticeHandoff.forOwner(owner).consume(token)
            val route = target?.route ?: AppRoute.Lms(messages = true)
            return route to (target?.inboxIds.orEmpty())
        }
        override fun isLmsNoticeResolved(route: AppRoute.Lms, owner: String): Boolean =
            lmsNoticeAckState.isResolved(route, owner)
        override fun markLmsNoticeResolved(route: AppRoute.Lms, owner: String) =
            lmsNoticeAckState.markResolved(route, owner)
        override fun retainLmsNoticeState(current: AppRoute, owner: String?) =
            lmsNoticeAckState.retainOnly(current, owner)
    }

    override val profile: KtorProfileBridge = object : KtorProfileBridge {
        override fun createAvatarStorage(epoch: Long, accountId: String): KtorProfileAvatarHandle {
            val storage = ProfileAvatarStorage(epoch, accountId)
            return object : KtorProfileAvatarHandle {
                override fun isCurrent(): Boolean = storage.isCurrent()
                override suspend fun readCustom(): ProfileCustomAvatar? = storage.readCustom()
                override suspend fun writeCustom(bitmap: ImageBitmap): Boolean = storage.writeCustom(bitmap)
                override suspend fun removeCustom(): Boolean = storage.removeCustom()
                override suspend fun schoolPortrait(url: String): ImageBitmap? = storage.schoolPortrait(url)
            }
        }
        override suspend fun cachedAccountAvatar(accountId: String, allowed: () -> Boolean): ImageBitmap? =
            com.xjtu.toolbox.harmony.cachedAccountAvatar(accountId, allowed)
        override val profileAvatarDecodeEdge: Int = PROFILE_AVATAR_DECODE_EDGE
        override val deviceDiagnosticsLabel: String = feedbackVersionLabel
        override fun readFeedbackDevice(): FeedbackDeviceInfo = com.xjtu.toolbox.harmony.readFeedbackDevice()
        override val feedbackSource: FeedbackSource get() = AppFeedbackSource
    }

    override val archive: KtorArchiveBridge = object : KtorArchiveBridge {
        override fun buildSettingsArchiveZip(): ByteArray? = buildPhoneSettingsArchiveZip()
        override suspend fun pickArchiveEntries(): Map<String, String>? = pickPhoneArchiveEntries()
        override fun importLedger(): ArchiveImportLedger = phoneArchiveImportLedger()
        override fun importTarget(manifest: ArchiveManifest, isCurrent: () -> Boolean): ArchiveImportTarget =
            phoneArchiveImportTarget(manifest, isCurrent)
        override fun createRemoteBackupHost(allowCredentials: Boolean, onScheduleChanged: () -> Unit): RemoteBackupHost =
            createHarmonyRemoteBackupHost(allowCredentials, onScheduleChanged)
    }

    override fun isOnline(): Boolean? = defaultNetworkOnline()
    override fun notify(message: String) = Host.notify(message)
    override fun errorMessage(error: Throwable, fallback: String): String =
        (error as? HostError)?.message ?: fallback
    override fun isExpiredError(error: Throwable): Boolean = error is Expired
    override fun refreshWidgets(target: String) = Host.post("updateForms", target)
    override fun setNetworkChangeListener(listener: (() -> Unit)?): () -> Unit {
        Host.onNetworkChanged = listener
        return { if (Host.onNetworkChanged === listener) Host.onNetworkChanged = null }
    }
    override suspend fun openExternalBrowser(url: String): Boolean =
        com.xjtu.toolbox.harmony.openExternalBrowser(url)
    override suspend fun nextLaunchIntent(): KtorLaunchIntent = Host.nextIntent().let {
        KtorLaunchIntent(it.shared, it.text, it.generation, it.images)
    }
    override fun currentLaunchGeneration(): Long = Host.launches.generation()
    override fun markLaunchRestored(epoch: Long) = Host.launches.restored(epoch)
    override fun acquireWindowBrightness(): () -> Unit = com.xjtu.toolbox.harmony.acquireWindowBrightness()
    override suspend fun verifyDevice(title: String, description: String): DeviceVerificationResult =
        com.xjtu.toolbox.harmony.verifyDevice(title, description)
    override suspend fun foregroundFix(radius: Int): Pair<Double, Double>? =
        com.xjtu.toolbox.harmony.foregroundFix(radius)
    override suspend fun pickSystemPhotos(maxCount: Int, maxEdge: Int): List<ByteArray> =
        com.xjtu.toolbox.harmony.pickSystemPhotos(maxCount, maxEdge.takeIf { it > 0 })
    override fun decodeCampusText(bytes: ByteArray): String = com.xjtu.toolbox.harmony.decodeCampusText(bytes)
    override suspend fun savePngToAlbum(image: ImageBitmap, name: String, isCurrent: () -> Boolean): Boolean =
        com.xjtu.toolbox.harmony.savePngToAlbum(image, name, isCurrent)
    override suspend fun saveAndViewPng(image: ImageBitmap, name: String, isCurrent: () -> Boolean): AlbumHandoff =
        com.xjtu.toolbox.harmony.saveAndViewPng(image, name, isCurrent)
    override suspend fun saveZip(name: String, bytes: ByteArray, current: () -> Boolean): Boolean =
        com.xjtu.toolbox.harmony.saveZip(name, bytes, current)
    override suspend fun pickZipText(paths: Set<String>): Map<String, String>? =
        com.xjtu.toolbox.harmony.pickZipText(paths)
    override suspend fun publicRequest(url: String, form: String?): String =
        com.xjtu.toolbox.harmony.publicRequest(url, form)
    override suspend fun appCacheDirectory(): String = com.xjtu.toolbox.harmony.appCacheDirectory()
    override fun lastModifiedMillis(path: String): Long = com.xjtu.toolbox.harmony.lastModifiedMillis(path)
    override fun enrollYearOf(epoch: Long, accountId: String): Int? =
        mobileAccounts.studentYearsFor(epoch, accountId)?.grade
    override fun createAgent(epoch: Long, accountId: String): KtorMobileAgentHandle =
        HarmonyAgentHandle(PhoneAgent(epoch, accountId))
    override suspend fun capturePageSnapshot(privacyBlocked: Boolean): String? = agentPageSnapshot(privacyBlocked)
    override fun createPlugins(navigate: (AppRoute) -> Unit, onSitesInvalidated: suspend (String) -> Unit): KtorPluginsHandle {
        val pluginHost = OhosPluginHost(navigate = navigate, onSitesInvalidated = onSitesInvalidated)
        return object : KtorPluginsHandle {
            override val host: MobilePluginHost get() = pluginHost
            override fun open(route: AppRoute) = pluginHost.open(route)
            override suspend fun reconcileInactive() = pluginHost.reconcileInactive()
            override suspend fun readSportsRunUi(): VerifiedWebUiScript? = pluginHost.readSportsRunUi()
            override suspend fun webRecord(pluginId: String): PluginArchiveStore.WebSession =
                com.xjtu.toolbox.harmony.webRecord(pluginId)
        }
    }
    override fun createUpdates(current: () -> Boolean): MobileUpdates =
        phoneUpdates(PHONE_VERSION, PHONE_CODE, marketEnabled = APPGALLERY_CHANNEL, current = current)
    override fun sportsBgLocationBridgeEnabled(): Boolean = SportsRunPreferences.bgLocationBridgeEnabled()
    override fun setSportsBgLocationBridgeEnabled(enabled: Boolean) =
        SportsRunPreferences.setBgLocationBridgeEnabled(enabled)
}
