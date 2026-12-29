package com.xjtu.toolbox.prwatch

import com.xjtu.toolbox.community.l10n.CommunityStrings

import io.github.dzhz.ui.theme.DzhzTheme
import io.github.dzhz.ui.controls.Icon
import io.github.dzhz.ui.controls.Text
import com.xjtu.toolbox.platform.showFailure
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.xjtu.toolbox.community.CommunityPage
import com.xjtu.toolbox.community.ConfirmDialog
import com.xjtu.toolbox.community.GithubAccount
import com.xjtu.toolbox.community.GithubApiException
import com.xjtu.toolbox.community.GithubDeviceAuthRepository
import com.xjtu.toolbox.community.GithubLoginScreen
import com.xjtu.toolbox.community.LocalCommunityBarScroll
import com.xjtu.toolbox.community.communityTime
import com.xjtu.toolbox.community.navigationBarBottom
import com.xjtu.toolbox.error.FriendlyError
import io.github.dzhz.ui.platform.BackHandler
import com.xjtu.toolbox.platform.showBriefMessage
import io.github.dzhz.ui.page.AppPageScaffold
import io.github.dzhz.ui.feedback.DropRefresh
import io.github.dzhz.ui.lists.ArrowPreference
import io.github.dzhz.ui.lists.PreferenceItem
import io.github.dzhz.ui.lists.SettingsCard
import io.github.dzhz.ui.feedback.EmptyState
import io.github.dzhz.ui.feedback.ErrorState
import io.github.dzhz.ui.feedback.LoadingState
import io.github.dzhz.ui.controls.PillButton
import io.github.dzhz.ui.lists.SmallTitle
import io.github.dzhz.ui.lists.SwitchPreference
import io.github.dzhz.ui.glass.rememberReportedScrollState
import io.github.dzhz.ui.theme.SemanticColors
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope

/** 装 PR 测试包这件事，各端给什么就能做什么。 */
interface PrWatchHost {
    /** 本机装着的 PR 测试包；每次回到页面都重新看。 */
    fun installed(): InstalledPr? = null

    /** 本应用自己就是某个 PR 的测试包时，是那个 PR 的编号：它只收自己的新包，不追踪别的。 */
    val ownPr: Int? get() = null

    /** 在 App 里下载并安装（要登录 GitHub）；null = 本端装不了，只能去浏览器下。 */
    val onInstall: ((PullRequest, PrPackage) -> Unit)? get() = null
}

/** PR 与 CI：开着的 PR、各项检查、最新安装包，以及追踪某一个。 */
@Composable
fun PrWatchScreen(
    account: GithubAccount,
    deviceAuth: GithubDeviceAuthRepository,
    host: PrWatchHost,
    onBack: () -> Unit,
    source: PrSource = remember(account) { GithubPrSource(account::get) },
    store: PrWatchStore = remember { PrWatchStore() },
) {
    val login by account.login.collectAsStateWithLifecycle()
    var signingIn by remember { mutableStateOf(false) }
    var opened by remember { mutableStateOf<PullRequest?>(null) }
    var tracked by remember { mutableIntStateOf(store.tracked) }
    LaunchedEffect(login) { if (login != null) signingIn = false }
    // 列表放在这一层：点进某个 PR 再回来不重查，不登录时一小时只有 60 次；滚动位置也留着
    val list = remember { PullListState() }
    LaunchedEffect(list.round, login) { list.load(source, signedIn = login != null, tracked = tracked) }
    val pages = rememberSaveableStateHolder()

    // 确认框要在某个 Scaffold 底下才画得出来
    AppPageScaffold {
        val strings = CommunityStrings.current
        val pull = opened
        when {
            signingIn -> {
                BackHandler { signingIn = false }
                GithubLoginScreen(
                    account = account,
                    auth = deviceAuth,
                    onBack = { signingIn = false },
                    title = strings.githubAccountTitle,
                    heading = strings.signInGithubHeading,
                    intro = strings.prSignInIntro,
                )
            }
            pull != null -> {
                BackHandler { opened = null }
                PullPage(
                    first = pull,
                    source = source,
                    host = host,
                    signedIn = login != null,
                    tracked = tracked == pull.number,
                    onTrack = { on ->
                        store.tracked = if (on) pull.number else 0
                        tracked = store.tracked
                    },
                    onSignIn = { signingIn = true },
                    onBack = { opened = null },
                )
            }
            else -> {
                BackHandler(onBack = onBack)
                pages.SaveableStateProvider("list") {
                    PullListPage(account, login, list, tracked, onOpen = { opened = it }, onSignIn = { signingIn = true }, onBack = onBack)
                }
            }
        }
    }
}

/** 不登录时每小时只有 60 次，只给最前面几个查检查。 */
private const val ANONYMOUS_CHECKS = 5
private const val SIGNED_IN_CHECKS = 20

private class PullListState {
    var pulls by mutableStateOf<List<PullRequest>?>(null)
        private set
    var error by mutableStateOf<String?>(null)
        private set
    var loading by mutableStateOf(true)
        private set
    val checks = mutableStateMapOf<String, List<CheckItem>>()

    /** 加一就重查。 */
    var round by mutableIntStateOf(0)

    suspend fun load(source: PrSource, signedIn: Boolean, tracked: Int) {
        loading = true
        loadPart(CommunityStrings.current.actionLoadPr, onError = { error = it }) {
            // 正在追踪的那个排最前
            val list = source.openPulls().sortedByDescending { it.number == tracked }
            pulls = list
            error = null
            coroutineScope {
                list.take(if (signedIn) SIGNED_IN_CHECKS else ANONYMOUS_CHECKS).map { pull ->
                    async { loadPart(CommunityStrings.current.actionLoadCi, onError = {}) { checks[pull.headSha] = source.checks(pull.headSha) } }
                }.awaitAll()
            }
        }
        loading = false
    }
}

@Composable
private fun PullListPage(
    account: GithubAccount,
    login: String?,
    state: PullListState,
    tracked: Int,
    onOpen: (PullRequest) -> Unit,
    onSignIn: () -> Unit,
    onBack: () -> Unit,
) {
    var confirmSignOut by remember { mutableStateOf(false) }
    val error = state.error
    val strings = CommunityStrings.current

    WatchPage(strings.prWatchTitle, onBack, refreshing = state.loading, onRefresh = { state.round++ }) {
        SettingsCard {
            PreferenceItem(
                title = strings.githubAccountTitle,
                summary = if (login == null) strings.prSignInSummary else null,
                value = login?.let { "@$it" } ?: strings.notSignedIn,
                showChevron = true,
                onClick = { if (login == null) onSignIn() else confirmSignOut = true },
            )
        }
        val list = state.pulls
        when {
            list == null && error != null -> ErrorState(error, onRetry = { state.round++ }, retrying = state.loading, compact = true)
            list == null -> LoadingState(compact = true)
            list.isEmpty() -> EmptyState(strings.noOpenPrs, compact = true)
            else -> {
                SmallTitle(strings.openPrsHeader)
                SettingsCard {
                    list.forEach { pull ->
                        val items = state.checks[pull.headSha]
                        PreferenceItem(
                            title = pull.title,
                            summary = listOfNotNull(
                                "#${pull.number}",
                                pull.author,
                                strings.prDraft.takeIf { pull.draft },
                                strings.prTracking.takeIf { pull.number == tracked },
                                items?.summary(),
                            ).joinToString(" · "),
                            onClick = { onOpen(pull) },
                            trailing = { StateText(items?.overall(), chevron = true) },
                        )
                    }
                }
                error?.let { Hint(strings.prRefreshFailedPrefix(it)) }
            }
        }
    }
    if (confirmSignOut) ConfirmDialog(
        title = strings.signOutGithubTitle,
        summary = strings.signOutPrSummary,
        confirm = strings.signOutGithubAction,
        danger = true,
        onDismiss = { confirmSignOut = false },
        onConfirm = {
            confirmSignOut = false
            account.signOut()
        },
    )
}

@Composable
private fun PullPage(
    first: PullRequest,
    source: PrSource,
    host: PrWatchHost,
    signedIn: Boolean,
    tracked: Boolean,
    onTrack: (Boolean) -> Unit,
    onSignIn: () -> Unit,
    onBack: () -> Unit,
) {
    val uri = LocalUriHandler.current
    val strings = CommunityStrings.current
    var pull by remember { mutableStateOf(first) }
    var checks by remember { mutableStateOf<List<CheckItem>?>(null) }
    var checksError by remember { mutableStateOf<String?>(null) }
    var build by remember { mutableStateOf<PrPackage?>(null) }
    var buildLoaded by remember { mutableStateOf(false) }
    var buildError by remember { mutableStateOf<String?>(null) }
    var loading by remember { mutableStateOf(true) }
    var round by remember { mutableIntStateOf(0) }
    LaunchedEffect(round, signedIn) {
        loading = true
        // 列表刚拉过，第一次进来不用再查一遍 PR 本身
        if (round > 0) loadPart(CommunityStrings.current.actionLoadPr, onError = ::showFailure) {
            val fresh = source.pull(first.number)
            // 有了新提交，旧提交的检查不能再挂在它名下
            if (fresh.headSha != pull.headSha) checks = null
            pull = fresh
        }
        coroutineScope {
            val current = pull
            listOf(
                async {
                    loadPart(CommunityStrings.current.actionLoadCi, onError = { checksError = it }) {
                        checks = source.checks(current.headSha)
                        checksError = null
                    }
                },
                async {
                    loadPart(CommunityStrings.current.actionLoadBuild, onError = { buildError = it }) {
                        build = source.latestBuild(current)
                        buildLoaded = true
                        buildError = null
                    }
                },
            ).awaitAll()
        }
        loading = false
    }
    fun open(url: String) {
        runCatching { uri.openUri(url) }.onFailure { showBriefMessage(CommunityStrings.current.noBrowserApp) }
    }

    WatchPage("PR #${first.number}", onBack, refreshing = loading, onRefresh = { round++ }) {
        Text(
            pull.title,
            style = DzhzTheme.type.title,
            fontWeight = FontWeight.Bold,
            modifier = Modifier.padding(horizontal = 24.dp, vertical = 8.dp),
        )
        SettingsCard {
            ArrowPreference(
                title = strings.openPrPage,
                summary = listOf(
                    pull.author,
                    when (pull.state) {
                        PrState.OPEN -> if (pull.draft) strings.prDraft else strings.prStateOpen
                        PrState.MERGED -> strings.prStateMerged
                        PrState.CLOSED -> strings.prStateClosed
                    },
                    pull.headSha.take(InstalledPr.SHORT_SHA),
                ).joinToString(" · "),
                onClick = { open(pull.pageUrl) },
            )
            if (host.ownPr == null) SwitchPreference(
                title = strings.trackPrTitle,
                summary = strings.trackPrSummary,
                checked = tracked,
                onCheckedChange = onTrack,
            )
        }

        SmallTitle(strings.prPackageHeader)
        val pkg = build
        when {
            buildError != null && pkg == null -> ErrorState(buildError.orEmpty(), onRetry = { round++ }, retrying = loading, compact = true)
            !buildLoaded -> LoadingState(compact = true)
            pkg == null -> Hint(noPackageText(pull))
            else -> PackageBlock(pull, pkg, host, signedIn, onSignIn, ::open)
        }

        SmallTitle("CI")
        val items = checks
        when {
            checksError != null && items == null -> ErrorState(checksError.orEmpty(), onRetry = { round++ }, retrying = loading, compact = true)
            items == null -> LoadingState(compact = true)
            items.isEmpty() -> Hint(strings.noChecksYet)
            else -> {
                Hint(items.summary())
                SettingsCard {
                    items.forEach { item ->
                        PreferenceItem(
                            title = item.name,
                            onClick = if (item.url.isNotEmpty()) ({ open(item.url) }) else null,
                            trailing = { StateText(item.state, chevron = item.url.isNotEmpty()) },
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun PackageBlock(
    pull: PullRequest,
    pkg: PrPackage,
    host: PrWatchHost,
    signedIn: Boolean,
    onSignIn: () -> Unit,
    open: (String) -> Unit,
) {
    val strings = CommunityStrings.current
    // 从安装器装完回来要重新看一眼
    var installed by remember { mutableStateOf(host.installed()) }
    LifecycleResumeEffect(host) {
        installed = host.installed()
        onPauseOrDispose { }
    }
    SettingsCard {
        PreferenceItem(
            title = pkg.headSha.take(InstalledPr.SHORT_SHA),
            summary = strings.prBuildSummary(pkg.runNumber, communityTime(pkg.createdAt), pkg.sizeBytes / 1_000_000),
            value = if (pkg.isInstalledAs(installed)) strings.prInstalled else null,
        )
    }
    if (pkg.headSha != pull.headSha) Hint(strings.prBuildOutdated(pull.headSha.take(InstalledPr.SHORT_SHA)))
    when (pull.state) {
        PrState.MERGED -> Hint(strings.prMergedHint)
        PrState.CLOSED -> Hint(strings.prClosedNoMoreBuilds)
        PrState.OPEN -> Unit
    }
    if (pkg.expired) {
        Hint(strings.prBuildExpired)
        return
    }
    val install = host.onInstall
    val direct = install != null && signedIn
    PillButton(
        text = if (direct) strings.downloadAndInstall else strings.downloadInBrowser,
        onClick = { if (install != null && signedIn) install(pull, pkg) else open(pkg.browserUrl) },
        primary = true,
        modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp),
    )
    if (install != null && !signedIn) SettingsCard {
        ArrowPreference(title = strings.signInGithubHeading, summary = strings.signInToDownloadSummary, onClick = onSignIn)
    } else if (direct) SettingsCard {
        ArrowPreference(title = strings.downloadInBrowser, summary = strings.downloadInBrowserSummary, onClick = { open(pkg.browserUrl) })
    } else {
        Hint(strings.browserSignInToDownload)
    }
    Hint(strings.prSecurityWarning)
}

internal fun noPackageText(pull: PullRequest): String {
    val strings = CommunityStrings.current
    return when {
        pull.state == PrState.MERGED -> strings.prMergedHint
        pull.state == PrState.CLOSED -> strings.prClosedNoPackage
        pull.draft -> strings.prDraftNoPackage
        else -> strings.prNoPackageYet
    }
}

/** 一页的外壳：可折叠标题、下拉刷新、整列滚动。 */
@Composable
private fun WatchPage(title: String, onBack: () -> Unit, refreshing: Boolean, onRefresh: () -> Unit, content: @Composable () -> Unit) {
    CommunityPage(title = title, onBack = onBack, edgeToEdgeBottom = true) { top ->
        DropRefresh(
            refreshing = refreshing,
            onRefresh = onRefresh,
            scrollBehavior = LocalCommunityBarScroll.current,
            topPadding = top,
            showLoading = false,
            modifier = Modifier.fillMaxSize(),
        ) {
            Column(Modifier.fillMaxSize().verticalScroll(rememberReportedScrollState())) {
                Spacer(Modifier.height(top))
                content()
                Spacer(Modifier.height(16.dp + navigationBarBottom()))
            }
        }
    }
}

/** 行尾的检查结果，箭头在它右边；[state] 为 null 是还没查到，只画箭头。 */
@Composable
private fun StateText(state: CheckState?, chevron: Boolean) = Row(verticalAlignment = Alignment.CenterVertically) {
    if (state != null) StateText(state)
    if (chevron) Icon(
        Icons.AutoMirrored.Filled.KeyboardArrowRight,
        contentDescription = null,
        tint = DzhzTheme.colors.muted.copy(alpha = 0.6f),
        modifier = Modifier.padding(start = 4.dp).size(20.dp),
    )
}

@Composable
private fun StateText(state: CheckState) {
    val colors = SemanticColors.current
    val strings = CommunityStrings.current
    val (text, color) = when (state) {
        CheckState.FAILED -> strings.checkFailed to colors.danger.foreground
        CheckState.RUNNING -> strings.checkRunning to colors.warning.foreground
        CheckState.PASSED -> strings.checkPassed to colors.success.foreground
        CheckState.SKIPPED -> strings.checkSkipped to DzhzTheme.colors.muted
    }
    Text(text, style = DzhzTheme.type.note, fontWeight = FontWeight.Medium, color = color)
}

@Composable
private fun Hint(text: String, color: Color = DzhzTheme.colors.muted) {
    Text(
        text,
        style = DzhzTheme.type.note,
        color = color,
        modifier = Modifier.fillMaxWidth().padding(horizontal = 28.dp, vertical = 4.dp),
    )
}

/** 一块一块地拉：哪块失败只影响哪块。 */
private suspend fun loadPart(action: String, onError: (String) -> Unit, block: suspend () -> Unit) {
    try {
        block()
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        onError(prErrorText(e, action))
    }
}

/** GitHub 的错误和学校登录没关系，不能走「登录已过期，请在我的里重新登录」那套说法。 */
fun prErrorText(e: Exception, action: String): String {
    val strings = CommunityStrings.current
    return when {
        e is GithubApiException && e.rateLimited -> strings.prRateLimited
        e is GithubApiException && e.statusCode == 404 -> strings.prNotFound
        e is GithubApiException -> strings.prHttpError(e.statusCode)
        else -> FriendlyError.of(e, action)
    }
}
