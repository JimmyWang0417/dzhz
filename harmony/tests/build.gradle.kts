plugins {
    alias(libs.plugins.kotlin.multiplatform)
    alias(libs.plugins.kotlin.serialization)
}

val repo = rootDir.parentFile.parentFile
val uiRoot = repo.resolve("thirdparty/compose-dzhz-ui").takeIf {
    it.resolve("ui/src/commonMain/kotlin").isDirectory
} ?: rootDir.parentFile.resolve(".deps/dzhz-ui")
fun stringsTask(module: String, pkg: String, name: String) =
    tasks.register<GenerateL10nTask>("generate$name") {
        l10nDir.set(repo.resolve("$module/src/commonMain/l10n"))
        packageName.set("com.xjtu.toolbox.$pkg.l10n")
        objectName.set(name)
        outputDir.set(layout.buildDirectory.dir("generated/l10n/$name"))
    }

val stringTables = listOf(
    stringsTask("shared/network", "network", "NetworkStrings"),
    stringsTask("shared/navigation", "navigation", "NavigationStrings"),
    stringsTask("shared/data", "shared.data", "SharedDataStrings"),
    stringsTask("data", "data", "DataStrings"),
    stringsTask("core", "core", "CoreStrings"),
    stringsTask("feature/lms", "lms", "LmsStrings"),
    stringsTask("feature/schedule", "schedule", "ScheduleStrings"),
    stringsTask("feature/settings", "settings", "SettingsStrings"),
    stringsTask("feature/webvpn", "webvpn", "WebVpnStrings"),
    stringsTask("feature/home", "home", "HomeStrings"),
    stringsTask("feature/campus", "campus", "CampusStrings"),
    stringsTask("feature/notice", "notice", "NoticeStrings"),
    stringsTask("shared/designsystem", "ui", "CommonStrings"),
)

// Compile the production parsers and original model against JVM actuals, without the SDK or AGP.
val campusSources = tasks.register<Sync>("campusSources") {
    from(uiRoot.resolve("ui/src/commonMain/kotlin")) { include("**/nav/PageRoute.kt") }
    from("../../shared/designsystem/src/commonMain/kotlin") { include("**/platform/PublicImageLoads.kt") }
    from("../../feature/home/src/commonMain/kotlin") { include("**/home/HomeStat.kt", "**/home/HomeScheduleStats.kt") }
    from("../../feature/webvpn/src/commonMain/kotlin") { include("**/browser/BrowserDownload.kt", "**/browser/BrowserPreferences.kt", "**/browser/ShareableUrl.kt", "**/browser/BrowserBack.kt", "**/browser/BrowserDestination.kt") }
    from("../client/src/commonMain/kotlin") { include("FrameInputs.kt", "ReplayTaskStore.kt", "LauncherRegistry.kt", "LauncherShortcutPreferences.kt", "OverlayOriginRect.kt", "StackForm.kt", "PluginArchive.kt", "AssetChunks.kt", "AssetPartition.kt", "Campus.kt", "PhoneSession.kt", "WebDavAutoSync.kt", "TermCalendarPolicy.kt", "StudySeatReminderPlan.kt", "ScheduleProxyReminderPlan.kt", "ExternalBrowserUrl.kt", "SwipeReminderWork.kt", "SportsRunPreferences.kt", "HarmonyNetworkFailure.kt", "HarmonyJsvmPolicy.kt", "HarmonyDocumentBackend.kt") }
    from("../../feature/lms/src/commonMain/kotlin") {
        include(
            "**/media/DownloadModels.kt", "**/media/DownloadedFilesHost.kt", "**/media/ExportedFileHistory.kt",
            "**/media/DownloadManager.kt", "**/media/DownloadTaskStore.kt", "**/media/DownloadsHost.kt",
            "**/media/JsonDownloadTaskStore.kt",
        )
    }
    from("../../feature/settings/src/commonMain/kotlin") { include("**/archive/StoredArchiveZip.kt") }
    from("../../feature/campus/src/commonMain/kotlin") { include("**/officialservices/OfficialServicesQuery.kt") }
    from("../../feature/schedule/src/commonMain/kotlin") { include("**/ScheduleExport.kt", "**/ScheduleDiff.kt", "**/ScheduleL10nHelpers.kt") }
    from("../../shared/data/src/commonMain/kotlin") {
        exclude("**/plugin/PluginExtendedCapabilities.kt", "**/plugin/PluginSharedCapabilityHost.kt", "**/plugin/PluginSubscriptionStore.kt")
    }
    from("../../shared/navigation/src/commonMain/kotlin") { include("**/home/AppServices.kt", "**/home/EnrollmentCertificate.kt", "**/nav/AppRoute.kt", "**/nav/NoticeCardRoute.kt", "**/nav/TodoCardRoute.kt", "**/widget/StackWidgetCard.kt", "**/widget/smart/*.kt") }
    from("../../shared/network/src/commonMain/kotlin") {
        include("**/weather/OpenMeteoForecast.kt", "**/browser/*.kt", "**/plugin/*.kt", "**/qrlogin/CasQrLogin.kt", "**/library/SeatQrLink.kt", "**/media/KtorDownloadChunks.kt")
        exclude("**/plugin/PluginSubscriptionStore.kt")
    }
    from("../../data/src/commonMain/kotlin") {
        include("**/lms/LmsDueStore.kt", "**/lms/LmsDueCollector.kt")
        include("**/notification/ExamReminderPlan.kt", "**/notification/ExamReminders.kt")
        include("**/zyxf/ZyxfApi.kt", "**/zyxf/ZyxfContent.kt", "**/zyxf/ZyxfTransfer.kt")
        include("**/notification/CommunityWatch.kt", "**/notification/ReminderState.kt", "**/notification/ReminderRules.kt")
        include("**/notification/CampusReminderWork.kt", "**/notification/LmsReminder.kt", "**/notification/CampusCardReminder.kt")
        include("**/notification/GradeCursorStore.kt", "**/notification/GradeReminder.kt", "**/notification/ScheduleReminder.kt", "**/notification/ExamChangeTracker.kt")
        include("**/notification/LmsNoticeHandoff.kt", "**/notification/LmsNoticeAckState.kt")
    }
    from("../../feature/notice/src/commonMain/kotlin") { include("**/inbox/OwnInbox.kt", "**/notice/l10n/NoticeModelL10n.kt") }
    from("../../data/src/ktorMain/kotlin") {
        include("**/agent/PidaiDeferredPayload.kt", "**/notification/DynamicSchedulePlan.kt", "**/mobile/KtorFaceCheckInPolicy.kt")
        include("**/home/KtorCouponSummary.kt", "**/home/KtorHomeUpdates.kt")
        include("**/mobile/KtorLaunchReceiver.kt", "**/mobile/KtorArchiveSelection.kt")
    }
    from("../../shared/navigation/src/commonMain/kotlin") { include("**/nav/XjtuDeepLink.kt") }
    into(layout.buildDirectory.dir("campusSources"))
}

val jvmActualSources = tasks.register<Sync>("jvmActualSources") {
    from("../../shared/data/src/ktorMain/kotlin")
    from("../../shared/data/src/jvmAndAndroidMain/kotlin") {
        include("**/auth/CasJvmCrypto.kt", "**/plugin/PluginJvmCrypto.kt")
    }
    from("../../data/src/jvmAndAndroidMain/kotlin") {
        include("**/archive/ArchiveIo.kt")
    }
    into(layout.buildDirectory.dir("jvmActualSources"))
}

val sharedTests = tasks.register<Sync>("sharedTests") {
    from("../../data/src/jvmTest/kotlin") {
        include("**/notification/LmsReminderPreferencesTest.kt", "**/notification/LmsReminderTest.kt", "**/notification/CampusReminderWorkTest.kt")
    }
    from("../../feature/jiaocai/src/jvmTest/kotlin") { include("**/jiaocai1/LocalPdfPrefetchTest.kt") }
    from("../../feature/webvpn/src/commonTest/kotlin") { include("**/browser/BrowserDownloadTest.kt", "**/browser/BrowserDirectoryTest.kt") }
    from("../../feature/lms/src/commonTest/kotlin") {
        include("**/media/ExportedFileHistoryTest.kt", "**/media/DownloadManagerTest.kt")
    }
    from("../../shared/network/src/commonTest/kotlin") { include("**/weather/OpenMeteoForecastTest.kt", "**/browser/SchoolLinksRulesTest.kt", "**/plugin/MarketIndexParserTest.kt") }
    from("../../shared/model/src/jvmTest/kotlin") { include("**/media/DownloadByteRangeTest.kt") }
    from("../../shared/model/src/commonTest/kotlin") {
        include("**/library/LibraryBookingOrderTest.kt", "**/notification/AutoQuietPolicyTest.kt")
        include("**/settings/BuildNoticesTest.kt", "**/inbox/InboxAcknowledgeTest.kt")
        include("**/schedule/SystemCalendarSyncTest.kt", "**/bulletin/MobileUpdatesTest.kt", "**/cache/SavedPagesTest.kt")
        include("**/l10n/L10nCoreTest.kt", "**/weather/WeatherReminderTest.kt", "**/notification/NoticeShortTitleTest.kt",
            "**/agent/PidaiTaskIsolationTest.kt")
    }
    from("../../shared/data/src/jvmTest/kotlin") {
        include("**/sports/RunSessionTest.kt", "**/sports/RunStartDetectorTest.kt")
        include("**/bulletin/BulletinFileRequestTest.kt", "**/inbox/SchoolInboxCoreTest.kt")
        include("**/schedule/JwxtScheduleParserTest.kt", "**/schedule/SchoolCourseApiCoreTest.kt", "**/faculty/FacultyDirectSourceTest.kt")
        include("**/library/LibraryPagesTest.kt", "**/library/LibraryPortableTest.kt")
        include("**/degree/AppDegreeSourceCoreTest.kt", "**/jwapp/ScoreApiCoreTest.kt")
        include("**/auth/CampusNetworkChangesTest.kt", "**/auth/CasFormTest.kt", "**/account/AccountTransactionsJvmTest.kt")
        include("**/jiaocai/TextbookQueryTest.kt")
        include("**/lms/LmsStudyStatsTest.kt", "**/lms/LmsClassroomTest.kt", "**/lms/LmsLearningRecordsTest.kt", "**/lms/LmsCourseToolsTest.kt")
        include("**/lms/LmsActivityMediaTest.kt", "**/lms/LmsReplayApiTest.kt", "**/lms/LmsCourseCatalogTest.kt")
        include("**/lms/LmsDeadlineFilterTest.kt", "**/lms/LmsMessageApiTest.kt")
    }
    into(layout.buildDirectory.dir("sharedTests"))
}

kotlin {
    jvmToolchain(21)
    jvm()
    sourceSets {
        commonMain {
            kotlin.srcDir(campusSources)
            stringTables.forEach { kotlin.srcDir(it) }
            kotlin.srcDir("../../shared/model/src/commonMain/kotlin")
            kotlin.srcDir("../../thirdparty/pinyin/src/commonMain/kotlin")
            resources.srcDir("../../shared/model/src/commonMain/resources")
            resources.srcDir("../../feature/termreport/src/commonMain/resources")
            kotlin.exclude("**/demo/**", "**/plugin/UiNodeWireCodec.kt")
            dependencies {
                implementation("org.jetbrains.compose.runtime:runtime:${libs.versions.composeMultiplatform.get()}")
                implementation(libs.kotlinx.coroutines.core)
                implementation(libs.kotlinx.serialization.json)
                implementation(libs.kotlinx.datetime)
                implementation(libs.ktor.client.core)
                // AppRoute -> PageRoute only needs NavKey; matches compose-dzhz-ui api(libs.miuix.nav.kmp).
                implementation("top.yukonga.miuix.kmp:miuix-nav:0.9.5-rc03") { isTransitive = false }
            }
        }
        jvmMain {
            kotlin.srcDir(jvmActualSources)
            kotlin.srcDir("../tools/profile")
            kotlin.srcDir("../../shared/model/src/jvmMain/kotlin")
            dependencies { implementation(libs.zxing.core) }
        }
        jvmTest {
            kotlin.srcDir(sharedTests)
            // Deferred: these tests target feat/harmonyos-only APIs or stricter origin rules diverged from origin/dev.
            kotlin.exclude(
                // Unmerged APIs (#1466-#1469, app/ dedup, or renamed dev contracts)
                "**/AcademicGatewayTest.kt",
                "**/ArchiveImportContractTest.kt",
                "**/CampusSessionTest.kt",
                "**/CampusWarmupTest.kt",
                "**/CollectionBusinessContractTest.kt",
                "**/CompositeCardTest.kt",
                "**/FriendTimetablesTest.kt",
                "**/HighFrequencyCollectionsTest.kt",
                "**/HolidayCalendarTest.kt",
                "**/LibraryGatewayTest.kt",
                "**/LmsBrowserCookiesTest.kt",
                "**/MobileHomeUsageTest.kt",
                "**/PreviewWorkTest.kt",
                "**/SchoolWhitelistBrowserCookiesTest.kt",
                // Origin/redirect policies kept at origin/dev (IsolatedOrigins.upgradedToHttps, etc.)
                "**/AttendanceOriginsTest.kt",
                "**/CampusLifeOriginsTest.kt",
                "**/CasAuthenticationTest.kt",
                "**/ClassroomOriginsTest.kt",
                "**/QmsOriginsTest.kt",
                "**/SsOriginsTest.kt",
                "**/VenueTransportTest.kt",
                // Transport/contract behavior diverged from origin/dev
                "**/AgentSharedContractsTest.kt",
                "**/CourseLinkCacheTest.kt",
                "**/GithubCommunityTest.kt",
                "**/LmsActivityReaderTest.kt",
                "**/PidaiDeferredWorkTest.kt",
                "**/ReminderSessionTest.kt",
                "**/ReplayTaskStoreTest.kt",
                "**/ScheduleSourcesTest.kt",
                "**/SecureAgentConfigTest.kt",
                "**/SsGatewayTest.kt",
                "**/TeachingTest.kt",
                "**/TextbookTransportTest.kt",
                "**/TranscriptTest.kt",
            )
        }
        jvmTest.dependencies {
            implementation(libs.jsoup)
            implementation("org.xerial:sqlite-jdbc:3.41.2.2")
            implementation(libs.ktor.client.mock)
            implementation(kotlin("test"))
            implementation(libs.kotlinx.coroutines.test)
        }
    }
}

tasks.withType<Test>().configureEach {
    // Shared assertions use the Chinese catalog regardless of the runner locale.
    systemProperty("user.language", "zh")
    systemProperty("user.country", "CN")
    val prefsDir = layout.buildDirectory.dir("preferences")
    doFirst { prefsDir.get().asFile.deleteRecursively() }
    systemProperty("xjtu.toolbox.keyValueRoot", prefsDir.get().asFile.absolutePath)
}

// Use the JVM compilation of the real shared catalog, without running any test classes.
val catalog = kotlin.targets.getByName("jvm").compilations.getByName("main")
tasks.register<JavaExec>("launcherProfile") {
    // The manifest has one static shortcut profile. Keep it independent of the build host.
    systemProperty("user.language", "zh")
    systemProperty("user.country", "CN")
    val app = file("../host/AppScope/app.json5")
    val module = file("../host/entry/src/main/module.json5")
    val resources = layout.buildDirectory.dir("launcher-resources").get().asFile
    inputs.files(app, module)
    outputs.dir(resources)
    doFirst { resources.deleteRecursively() }
    classpath(catalog.output.allOutputs, catalog.runtimeDependencyFiles)
    mainClass.set("com.xjtu.toolbox.harmony.build.LauncherProfileKt")
    args(app, module, resources)
}
