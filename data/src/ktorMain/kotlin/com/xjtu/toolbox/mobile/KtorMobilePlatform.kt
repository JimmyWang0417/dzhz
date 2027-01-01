package com.xjtu.toolbox.mobile

import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.ImageBitmap
import androidx.lifecycle.Lifecycle
import com.xjtu.toolbox.account.BrowserSessionHandoff
import com.xjtu.toolbox.account.KtorAccounts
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
import com.xjtu.toolbox.archive.remote.RemoteBackupHost
import com.xjtu.toolbox.auth.AccountType
import com.xjtu.toolbox.bulletin.MobileUpdates
import com.xjtu.toolbox.calendar.CalendarImageSaveResult
import com.xjtu.toolbox.calendar.CalendarImageSource
import com.xjtu.toolbox.calendar.SchoolCalendarImage
import com.xjtu.toolbox.card.KtorCampusCard
import com.xjtu.toolbox.card.MealReportExport
import com.xjtu.toolbox.community.CommunityActivityKind
import com.xjtu.toolbox.data.l10n.DataStrings
import com.xjtu.toolbox.dzpz.TranscriptSaveSink
import com.xjtu.toolbox.emptyroom.SeatReminderRequest
import com.xjtu.toolbox.feedback.FeedbackDeviceInfo
import com.xjtu.toolbox.feedback.FeedbackSource
import com.xjtu.toolbox.game.MergeDisplay
import com.xjtu.toolbox.game.merge.MergeGameSession
import com.xjtu.toolbox.home.AppService
import com.xjtu.toolbox.home.CachedHomeStat
import com.xjtu.toolbox.home.HomeStat
import com.xjtu.toolbox.home.PublicHomeCards
import com.xjtu.toolbox.jiaocai1.Jiaocai1PageDisk
import com.xjtu.toolbox.jiaocai1.Jiaocai1ShelfRecord
import com.xjtu.toolbox.jiaocai1.Jiaocai1ShelfStore
import com.xjtu.toolbox.jiaocai1.LocalPdfBookStore
import com.xjtu.toolbox.library.LibraryBookingTimer
import com.xjtu.toolbox.library.LibrarySeatFact
import com.xjtu.toolbox.library.MyBookingInfo
import com.xjtu.toolbox.library.QuietSeatRefreshTarget
import com.xjtu.toolbox.liveview.CampusLiveActivityPolicy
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
import com.xjtu.toolbox.nav.AppRoute
import com.xjtu.toolbox.notification.DynamicScheduleNotice
import com.xjtu.toolbox.notification.NoticeWatchState
import com.xjtu.toolbox.notification.ReminderKind
import com.xjtu.toolbox.platform.AlbumHandoff
import com.xjtu.toolbox.platform.BleGatt
import com.xjtu.toolbox.plugin.MobilePluginHost
import com.xjtu.toolbox.plugin.PluginArchiveStore
import com.xjtu.toolbox.plugin.PluginWebTarget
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
import com.xjtu.toolbox.zyxf.ZyxfBrowseHost
import kotlin.time.Instant
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlinx.datetime.LocalDate

internal class KtorLaunchIntent(
    val shared: Boolean,
    val text: String,
    val generation: Long,
    val images: List<ByteArray> = emptyList(),
)

internal data class KtorAgentDocResult(
    val text: String,
    val images: List<String>,
)

internal interface KtorAgentDocReader {
    suspend fun read(
        name: String,
        bytes: ByteArray,
        pages: String?,
        mode: String,
        textOffset: Int,
        query: String?,
    ): KtorAgentDocResult
}

internal interface KtorMobileAgentHandle {
    val host: AgentHost
    val accountId: String
    var greetingName: String
    var onPidaiTasksChanged: (() -> Unit)?
    var termWeekProvider: (() -> Int?)?
    var loginKeyValue: String
    var mfaSource: Flow<AgentMfaRequest?>?
    var academicQueries: AcademicQueries?

    fun isCurrentAccount(): Boolean
    fun captureSession(): () -> Boolean
    fun loadConfig(): AgentConfig
    fun voiceAvailable(config: AgentConfig): Boolean
    fun memory(): AgentMemory
    fun imageDataUri(path: String): String?
    suspend fun savePageSnapshot(dataUri: String): String? = null
    fun receiveSharedText(text: String): Boolean
    suspend fun receiveShared(text: String, images: List<ByteArray>): Boolean
    suspend fun pickImages(room: Int, onPicked: (List<String>) -> Unit)
    fun createSession(): AgentViewModel
    fun newDocReader(): KtorAgentDocReader
}

internal interface KtorBrowserOriginRect {
    val x: Float
    val y: Float
    val width: Float
    val height: Float
    val cornerPx: Float
}

internal data class KtorBrowserOpenSpec(
    val startUrl: String,
    val thenUrl: String,
    val staticLink: Boolean,
    val epoch: Long,
    val accountId: String?,
    val target: PluginWebTarget? = null,
    val plugin: PluginArchiveStore.WebSession? = null,
    val pluginVisible: () -> Boolean = { true },
    val handoff: BrowserSessionHandoff? = null,
    val parent: MobileEmbeddedBrowserPage? = null,
    val publicEntry: String? = null,
    val followLinks: Boolean = false,
    val originRect: KtorBrowserOriginRect? = null,
    val pluginCookieHosts: List<String>? = null,
    val faceCheckIn: Boolean = false,
    val canContinue: (String) -> Boolean = { true },
)

internal interface KtorFaceCheckInBrowserHandle {
    val url: String
    val failure: String?
    val shown: Boolean
    val progress: Float?
    val cameraConfirming: Boolean
    val attempt: Int
    var bounds: Rect
    fun current(): Boolean
    fun setFaceVisible(visible: Boolean)
    suspend fun show(): Boolean
    fun updateArea(darkTheme: Boolean)
    fun decideFaceCamera(allow: Boolean)
    suspend fun evaluateFaceScript(script: String): String?
    fun retry()
    fun close()
}

internal interface KtorBrowserBridge {
    fun openPage(spec: KtorBrowserOpenSpec, lmsIdentity: KtorLmsIdentity): MobileEmbeddedBrowserPage
    fun createSportsRunController(
        entry: String,
        epoch: Long,
        accountId: String,
        webUi: VerifiedWebUiScript?,
        themeSnapshot: () -> SportsRunThemeColors,
        onClose: (Boolean) -> Unit,
    ): MobileSportsRunController
    fun createFaceCheckInController(
        entry: String,
        epoch: Long,
        accountId: String,
    ): KtorFaceCheckInBrowserHandle
}

internal interface KtorVoiceBridge {
    suspend fun requestMicrophonePermission(): SpeechPermission
    val systemSpeechCapture: SpeechCapture
    suspend fun transcribeSpeech(apiKey: String, wav: ByteArray): Result<String>
    suspend fun transcribeOffline(wav: ByteArray): Result<String>
}

internal interface KtorShortcutsBridge {
    fun candidates(): List<AppService>
    fun resolveUri(uri: String): AppRoute?
    fun selectedIds(catalog: List<AppService>): List<String>
    fun saveIds(ids: List<String>, catalog: List<AppService>): List<String>
    fun toCsv(ids: List<String>): String
    suspend fun isSupported(): Boolean
    suspend fun sync(csv: String): String
}

internal interface KtorBleTransportHandle {
    val gatt: BleGatt
    suspend fun requestPermission(): Boolean
    fun close()
}

internal interface KtorGameSurfaceHandle {
    val ready: Boolean
    fun display(bounds: Rect, state: MergeDisplay)
    fun close()
}

internal interface KtorGameBridge {
    fun setAudioForeground(active: Boolean)
    fun createBleGatt(): KtorBleTransportHandle
    fun createNearLink(): KtorBleTransportHandle
    suspend fun hopLandmarks(): List<ImageBitmap>
    fun createSurface(session: MergeGameSession, onLost: () -> Unit): KtorGameSurfaceHandle
    fun onMergeRendererLost(onBack: () -> Unit)
}

internal interface KtorStudyHostHandle {
    val host: ZyxfBrowseHost
    val files: ExportedFileHistory
    fun isCurrent(): Boolean
    suspend fun saveZyxfFile(fileId: Int): String?
}

internal interface KtorReplayDownloadsHandle {
    val delegate: KtorLmsReplayDelegate
    val manager: DownloadManager
    fun canPlayLocal(uri: String): Boolean
    fun playback(task: DownloadTask): VideoPlayRequest?
}

internal interface KtorMediaBridge {
    fun exportedFileHistory(accountId: String): ExportedFileHistory
    fun createVideoPlayer(
        allowLocalReplay: (String) -> Boolean = { false },
        ownsAccount: () -> Boolean,
    ): VideoPlayerHost
    fun createStudyHost(epoch: Long, accountId: String?, scope: CoroutineScope): KtorStudyHostHandle
    fun createLmsFiles(epoch: Long, accountId: String, files: ExportedFileHistory): KtorLmsFileDelegate
    fun createReplayDownloads(
        epoch: Long,
        accountId: String,
        scope: CoroutineScope,
        freshDetail: suspend (Int) -> LmsActivity,
    ): KtorReplayDownloadsHandle
    fun downloadDirInfo(hasReplayDirectory: Boolean): DownloadDirInfo
    fun mealReportExport(isCurrent: () -> Boolean): MealReportExport
    fun transcriptSaver(
        epoch: Long,
        accountId: String?,
        scope: CoroutineScope,
        files: ExportedFileHistory,
    ): TranscriptSaveSink
}

internal interface KtorReportArchivesHandle {
    val calendar: TermReportCalendar
    suspend fun cachedHomeStat(now: Long): CachedHomeStat?
    suspend fun homeStat(): HomeStat?
}

internal interface KtorReportBridge {
    suspend fun loadInstallDate(): LocalDate?
    suspend fun loadLogoDataUri(): String?
    suspend fun loadProjectStory(refresh: Boolean): ProjectStory?
    suspend fun publicRedirect(url: String): Pair<Int, String?>
    fun createArchives(
        accountId: String?,
        calendarSource: com.xjtu.toolbox.calendar.SchoolCalendarSource,
        isCurrent: () -> Boolean,
    ): KtorReportArchivesHandle
    fun createEnvironment(
        accountId: String?,
        accountType: AccountType,
        schedule: KtorScheduleHost,
        card: KtorCampusCard,
        epoch: Long,
        archives: KtorReportArchivesHandle,
        installedAt: () -> LocalDate?,
    ): ReportPageEnv
    fun createViewer(scope: CoroutineScope, isCurrent: () -> Boolean): ReportViewerSurface
    fun createMusicOutput(isCurrent: () -> Boolean): MusicOutput
}

internal interface KtorTextbooksBridge {
    val shelf: Jiaocai1ShelfStore
    fun createLocalPdfStore(): LocalPdfBookStore
    suspend fun importLocalPdf(shelf: Jiaocai1ShelfStore): Jiaocai1ShelfRecord?
    fun disk(accountId: String): Jiaocai1PageDisk
    fun partition(accountId: String): String
    val textbookPageCacheDir: String
    val pageTempPrefix: String
}

internal interface KtorCalendarBridge {
    val readHost: CalendarReadHost
    val changes: StateFlow<Long>
    val preferences: SystemCalendarPreferences
    val supportsAgentCalendar: Boolean
    val images: CalendarImageSource
    fun icsPicker(onLoaded: (String) -> Unit): IcsPicker
    fun createWriter(isCurrent: () -> Boolean): SystemCalendarWriter
    suspend fun openEvent(event: SystemCalendarEvent, isCurrent: () -> Boolean): Boolean
    suspend fun shareIcs(content: String, fileName: String, enqueueWith: ((() -> Unit) -> Unit)?): Boolean
    suspend fun readScope(): String?
    suspend fun events(from: Instant, to: Instant, accountNamespace: String?): List<SystemCalendarEvent>
    fun bumpChanges()
    suspend fun exportCalendarImage(
        image: SchoolCalendarImage,
        bytes: ByteArray,
        files: ExportedFileHistory,
        isCurrent: () -> Boolean,
    ): CalendarImageSaveResult
}

internal interface KtorScheduleNotificationsHandle {
    val settingsRevision: Long
    val controls: DynamicScheduleControls
    val access: String
    suspend fun refreshAccess(): Boolean
    suspend fun requestPermission(): Boolean?
    suspend fun show(notice: DynamicScheduleNotice?, clickUri: String, current: (() -> Boolean)?)
    suspend fun openSettings()
    suspend fun openSceneSettings()
    suspend fun syncProxyRemindersFromSchedule(
        courses: List<CourseItem>,
        termStart: LocalDate?,
        exams: List<ExamItem>,
        holidays: Set<LocalDate>,
        nowMs: Long,
        enabled: Boolean,
        current: () -> Boolean,
    )
}

internal interface KtorCampusSwitchesHandle {
    val switches: StateFlow<Set<ReminderKind>?>
    suspend fun reconcile(kind: ReminderKind? = null, enabled: Boolean? = null)
}

internal interface KtorNoticeDeliveryHandle {
    val campus: KtorCampusSwitchesHandle
    val subscriptions: StateFlow<Set<CommunityActivityKind>>
    val watchState: NoticeWatchState
    suspend fun observeCommunity()
    suspend fun schedule(report: Boolean)
    fun apply(enabled: Boolean)
    suspend fun requestPermission(result: (Boolean) -> Unit)
    fun subscribe(kind: CommunityActivityKind, enabled: Boolean)
    fun handleIntent(text: String, open: (AppRoute) -> Unit, forwardToAgent: (AgentForward) -> Unit): Boolean
    suspend fun refreshHomeNotices(
        owner: String?,
        cards: PublicHomeCards,
        isCurrent: () -> Boolean,
    ): HomeStat?
}

internal interface KtorNotificationsBridge {
    fun createScheduleNotifications(): KtorScheduleNotificationsHandle
    fun createNoticeDelivery(agent: KtorMobileAgentHandle, scope: CoroutineScope): KtorNoticeDeliveryHandle
    suspend fun bindLocalReminders(lifecycle: Lifecycle, epoch: Long, accountId: String?)
    fun installStudySeatHooks()
    fun clearStudySeatHooks()
    fun seatReminderRequest(scope: CoroutineScope, isCurrent: () -> Boolean): SeatReminderRequest
    val bulletinQuietChanges: StateFlow<Boolean>
    fun bulletinQuietEnabled(): Boolean
    fun setBulletinQuietEnabled(enabled: Boolean)
    fun claimQuietSeatRefresh(owner: String, now: Instant): QuietSeatRefreshTarget?
    fun updateSeatCard(
        owner: String?,
        booking: MyBookingInfo?,
        expectedSeat: LibrarySeatFact? = null,
    ): (suspend (() -> Boolean) -> Unit)?
    fun confirmQuietSeatAtDesk(owner: String?, booking: MyBookingInfo, confirmedAtMs: Long)
    fun loadLibraryTimer(owner: String?): LibraryBookingTimer?
    fun saveLibraryTimer(owner: String?, timer: LibraryBookingTimer?)
    fun readSmartSeatFact(owner: String): String?
    fun publishAttendancePartition(accountId: String, accountType: AccountType)
    suspend fun syncWebDavDeferredSchedule(accountId: String?, isCurrent: () -> Boolean)
    suspend fun syncPidaiDeferredSchedule(accountId: String, isCurrent: () -> Boolean)
    fun onLmsNoticeAcknowledged(route: AppRoute.Lms, owner: String, ids: List<String>)
    fun consumeLmsNoticeToken(uri: String, owner: String?): Pair<AppRoute.Lms, List<String>>?
    fun isLmsNoticeResolved(route: AppRoute.Lms, owner: String): Boolean
    fun markLmsNoticeResolved(route: AppRoute.Lms, owner: String)
    fun retainLmsNoticeState(current: AppRoute, owner: String?)
    suspend fun syncLiveView(
        id: Int,
        event: String,
        sequence: Int,
        title: String,
        content: String,
        capsuleText: String,
        clickUri: String,
        countdownEndMs: Long? = null,
        paused: Boolean = false,
        progress: Int? = null,
    ): String = "unsupported"
    suspend fun stopLiveView(id: Int): String = "unsupported"
    suspend fun syncCampusLiveActivity(
        snapshot: CampusLiveActivityPolicy.Snapshot,
        nowEpochMs: Long = kotlin.time.Clock.System.now().toEpochMilliseconds(),
    ): String = "unsupported"
    suspend fun clearCampusLiveActivity() {}
}

internal interface KtorPluginsHandle {
    val host: MobilePluginHost
    fun open(route: AppRoute)
    suspend fun reconcileInactive()
    suspend fun readSportsRunUi(): VerifiedWebUiScript?
    suspend fun webRecord(pluginId: String): PluginArchiveStore.WebSession
}

internal interface KtorProfileAvatarHandle {
    fun isCurrent(): Boolean
    suspend fun readCustom(): ProfileCustomAvatar?
    suspend fun writeCustom(bitmap: ImageBitmap): Boolean
    suspend fun removeCustom(): Boolean
    suspend fun schoolPortrait(url: String): ImageBitmap?
}

internal interface KtorProfileBridge {
    fun createAvatarStorage(epoch: Long, accountId: String): KtorProfileAvatarHandle
    suspend fun cachedAccountAvatar(accountId: String, allowed: () -> Boolean): ImageBitmap?
    val profileAvatarDecodeEdge: Int
    val deviceDiagnosticsLabel: String
    fun readFeedbackDevice(): FeedbackDeviceInfo
    val feedbackSource: FeedbackSource
}

internal interface KtorArchiveBridge {
    fun buildSettingsArchiveZip(): ByteArray?
    suspend fun pickArchiveEntries(): Map<String, String>?
    fun importLedger(): ArchiveImportLedger
    fun importTarget(manifest: ArchiveManifest, isCurrent: () -> Boolean): ArchiveImportTarget
    fun createRemoteBackupHost(
        allowCredentials: Boolean,
        onScheduleChanged: () -> Unit = {},
    ): RemoteBackupHost
}

internal interface KtorMobilePlatform {
    val appVersion: String
    val appVersionCode: Int
    val appPreview: Boolean
    val marketChannelEnabled: Boolean
    val accounts: KtorAccounts
    val qrCamera: QrCamera
    val voice: KtorVoiceBridge
    val shortcuts: KtorShortcutsBridge
    val browser: KtorBrowserBridge
    val game: KtorGameBridge
    val media: KtorMediaBridge
    val report: KtorReportBridge
    val textbooks: KtorTextbooksBridge
    val calendar: KtorCalendarBridge
    val notifications: KtorNotificationsBridge
    val profile: KtorProfileBridge
    val archive: KtorArchiveBridge

    fun isOnline(): Boolean?
    fun notify(message: String)
    fun errorMessage(error: Throwable, fallback: String = DataStrings.current.ktorActionFailed): String
    fun isExpiredError(error: Throwable): Boolean
    fun refreshWidgets(target: String = "")
    fun setNetworkChangeListener(listener: (() -> Unit)?): () -> Unit
    suspend fun openExternalBrowser(url: String): Boolean
    suspend fun nextLaunchIntent(): KtorLaunchIntent
    fun currentLaunchGeneration(): Long
    fun markLaunchRestored(epoch: Long)
    fun acquireWindowBrightness(): () -> Unit
    fun acquireWindowPrivacy(): () -> Unit = {}
    suspend fun verifyDevice(title: String, description: String): DeviceVerificationResult
    suspend fun foregroundFix(radius: Int): Pair<Double, Double>?
    suspend fun pickSystemPhotos(maxCount: Int, maxEdge: Int = 0): List<ByteArray>
    fun decodeCampusText(bytes: ByteArray): String
    suspend fun savePngToAlbum(image: ImageBitmap, name: String, isCurrent: () -> Boolean): Boolean
    suspend fun saveAndViewPng(image: ImageBitmap, name: String, isCurrent: () -> Boolean): AlbumHandoff
    suspend fun saveZip(name: String, bytes: ByteArray, current: () -> Boolean): Boolean
    suspend fun pickZipText(paths: Set<String>): Map<String, String>?
    suspend fun publicRequest(url: String, form: String? = null): String
    suspend fun appCacheDirectory(): String
    fun lastModifiedMillis(path: String): Long
    fun enrollYearOf(epoch: Long, accountId: String): Int?
    fun createAgent(epoch: Long, accountId: String): KtorMobileAgentHandle
    suspend fun capturePageSnapshot(privacyBlocked: Boolean): String?
    fun createPlugins(navigate: (AppRoute) -> Unit, onSitesInvalidated: suspend (String) -> Unit): KtorPluginsHandle
    fun createUpdates(current: () -> Boolean): MobileUpdates
    fun sportsBgLocationBridgeEnabled(): Boolean
    fun setSportsBgLocationBridgeEnabled(enabled: Boolean)
    val platformTag: String get() = "ktor"
    val telemetryEndpoint: String? get() = null
    fun schoolLinksPlatformNote(): String? = null
    fun externalStudySceneSpec(): ExternalStudySceneSpec? = null
    fun externalStudySceneEnabled(): Boolean = false
    suspend fun setExternalStudySceneEnabled(enabled: Boolean): Boolean = false
    suspend fun supportsFormManager(): Boolean = false
    suspend fun openFormManager(): Boolean = false
}

internal fun CoroutineScope.platformAction(
    platform: KtorMobilePlatform,
    block: suspend () -> Unit,
) = launch {
    try {
        block()
    } catch (e: CancellationException) {
        throw e
    } catch (e: Throwable) {
        if (platform.isExpiredError(e)) platform.notify(DataStrings.current.ktorSessionIncompleteOrExpired)
        else platform.notify(platform.errorMessage(e, DataStrings.current.ktorActionFailedRetry))
    }
}
