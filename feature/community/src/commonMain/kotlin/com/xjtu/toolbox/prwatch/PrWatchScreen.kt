package com.xjtu.toolbox.prwatch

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
import com.xjtu.toolbox.platform.BackHandler
import com.xjtu.toolbox.platform.showBriefMessage
import com.xjtu.toolbox.ui.components.AppPageScaffold
import com.xjtu.toolbox.ui.components.AppPullToRefresh
import com.xjtu.toolbox.ui.components.ArrowPreference
import com.xjtu.toolbox.ui.components.CouiPreferenceItem
import com.xjtu.toolbox.ui.components.CouiSettingsCard
import com.xjtu.toolbox.ui.components.EmptyState
import com.xjtu.toolbox.ui.components.ErrorState
import com.xjtu.toolbox.ui.components.LoadingState
import com.xjtu.toolbox.ui.components.SmallTitle
import com.xjtu.toolbox.ui.components.SwitchPreference
import com.xjtu.toolbox.ui.glass.rememberReportedScrollState
import com.xjtu.toolbox.ui.theme.SemanticColors
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import top.yukonga.miuix.kmp.basic.Button
import top.yukonga.miuix.kmp.basic.ButtonDefaults
import top.yukonga.miuix.kmp.basic.Icon
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.theme.MiuixTheme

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
        val pull = opened
        when {
            signingIn -> {
                BackHandler { signingIn = false }
                GithubLoginScreen(
                    account = account,
                    auth = deviceAuth,
                    onBack = { signingIn = false },
                    title = "GitHub 账号",
                    heading = "登录 GitHub",
                    intro = "登录后可以直接在这里下载安装 PR 的测试包，社区也用这个账号。",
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
        loadPart("加载 PR", onError = { error = it }) {
            // 正在追踪的那个排最前
            val list = source.openPulls().sortedByDescending { it.number == tracked }
            pulls = list
            error = null
            coroutineScope {
                list.take(if (signedIn) SIGNED_IN_CHECKS else ANONYMOUS_CHECKS).map { pull ->
                    async { loadPart("加载 CI", onError = {}) { checks[pull.headSha] = source.checks(pull.headSha) } }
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

    WatchPage("PR 与 CI", onBack, refreshing = state.loading, onRefresh = { state.round++ }) {
        CouiSettingsCard {
            CouiPreferenceItem(
                title = "GitHub 账号",
                summary = if (login == null) "登录后可以直接安装测试包，查询次数也更多" else null,
                value = login?.let { "@$it" } ?: "未登录",
                showChevron = true,
                onClick = { if (login == null) onSignIn() else confirmSignOut = true },
            )
        }
        val list = state.pulls
        when {
            list == null && error != null -> ErrorState(error, onRetry = { state.round++ }, retrying = state.loading, compact = true)
            list == null -> LoadingState(compact = true)
            list.isEmpty() -> EmptyState("现在没有开着的 PR", compact = true)
            else -> {
                SmallTitle("开着的 PR")
                CouiSettingsCard {
                    list.forEach { pull ->
                        val items = state.checks[pull.headSha]
                        CouiPreferenceItem(
                            title = pull.title,
                            summary = listOfNotNull(
                                "#${pull.number}",
                                pull.author,
                                "草稿".takeIf { pull.draft },
                                "正在追踪".takeIf { pull.number == tracked },
                                items?.summary(),
                            ).joinToString(" · "),
                            onClick = { onOpen(pull) },
                            trailing = { StateText(items?.overall(), chevron = true) },
                        )
                    }
                }
                error?.let { Hint("刷新失败，上面是之前的内容。$it") }
            }
        }
    }
    if (confirmSignOut) ConfirmDialog(
        title = "退出 GitHub 账号？",
        summary = "社区也会一起退出。",
        confirm = "退出登录",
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
        if (round > 0) loadPart("加载 PR", onError = ::showBriefMessage) {
            val fresh = source.pull(first.number)
            // 有了新提交，旧提交的检查不能再挂在它名下
            if (fresh.headSha != pull.headSha) checks = null
            pull = fresh
        }
        coroutineScope {
            val current = pull
            listOf(
                async {
                    loadPart("加载 CI", onError = { checksError = it }) {
                        checks = source.checks(current.headSha)
                        checksError = null
                    }
                },
                async {
                    loadPart("加载安装包", onError = { buildError = it }) {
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
        runCatching { uri.openUri(url) }.onFailure { showBriefMessage("没有可以打开网页的应用") }
    }

    WatchPage("PR #${first.number}", onBack, refreshing = loading, onRefresh = { round++ }) {
        Text(
            pull.title,
            style = MiuixTheme.textStyles.title4,
            fontWeight = FontWeight.Bold,
            modifier = Modifier.padding(horizontal = 24.dp, vertical = 8.dp),
        )
        CouiSettingsCard {
            ArrowPreference(
                title = "打开 PR 页面",
                summary = listOf(
                    pull.author,
                    when (pull.state) {
                        PrState.OPEN -> if (pull.draft) "草稿" else "开着"
                        PrState.MERGED -> "已合并"
                        PrState.CLOSED -> "已关闭"
                    },
                    pull.headSha.take(InstalledPr.SHORT_SHA),
                ).joinToString(" · "),
                onClick = { open(pull.pageUrl) },
            )
            if (host.ownPr == null) SwitchPreference(
                title = "追踪这个 PR",
                summary = "每次启动查一次，有新的安装包就提示",
                checked = tracked,
                onCheckedChange = onTrack,
            )
        }

        SmallTitle("安装包")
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
            items.isEmpty() -> Hint("这次提交还没有检查。")
            else -> {
                Hint(items.summary())
                CouiSettingsCard {
                    items.forEach { item ->
                        CouiPreferenceItem(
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
    // 从安装器装完回来要重新看一眼
    var installed by remember { mutableStateOf(host.installed()) }
    LifecycleResumeEffect(host) {
        installed = host.installed()
        onPauseOrDispose { }
    }
    CouiSettingsCard {
        CouiPreferenceItem(
            title = pkg.headSha.take(InstalledPr.SHORT_SHA),
            summary = "第 ${pkg.runNumber} 次构建 · ${communityTime(pkg.createdAt)} · ${pkg.sizeBytes / 1_000_000} MB",
            value = if (pkg.isInstalledAs(installed)) "已安装" else null,
        )
    }
    if (pkg.headSha != pull.headSha) Hint("最新提交 ${pull.headSha.take(InstalledPr.SHORT_SHA)} 的包还没出来，这是之前提交的。")
    when (pull.state) {
        PrState.MERGED -> Hint("这个 PR 已合并，换回开发版就能用到。")
        PrState.CLOSED -> Hint("这个 PR 已关闭，不会再有新的包。")
        PrState.OPEN -> Unit
    }
    if (pkg.expired) {
        Hint("安装包已过期，重跑一次 CI 才有。")
        return
    }
    val install = host.onInstall
    val direct = install != null && signedIn
    Button(
        onClick = { if (install != null && signedIn) install(pull, pkg) else open(pkg.browserUrl) },
        colors = ButtonDefaults.buttonColorsPrimary(),
        modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp),
    ) {
        Text(if (direct) "下载并安装" else "去浏览器下载", color = MiuixTheme.colorScheme.onPrimary)
    }
    if (install != null && !signedIn) CouiSettingsCard {
        ArrowPreference(title = "登录 GitHub 账号", summary = "登录后可以直接在这里下载安装", onClick = onSignIn)
    } else if (direct) CouiSettingsCard {
        ArrowPreference(title = "去浏览器下载", summary = "这里下载不了时用，浏览器里也要登录过 GitHub", onClick = { open(pkg.browserUrl) })
    } else {
        Hint("浏览器里要登录过 GitHub 才能下载。")
    }
    Hint("测试包是还没合并的代码，装之前先看一眼改了什么，不要在里面登录不想给它看到的账号。")
}

internal fun noPackageText(pull: PullRequest): String = when {
    pull.state == PrState.MERGED -> "这个 PR 已合并，换回开发版就能用到。"
    pull.state == PrState.CLOSED -> "这个 PR 已关闭，没有安装包。"
    pull.draft -> "草稿默认不出安装包：给 PR 贴上 ci/apk 标签，再推送一次就有。"
    else -> "还没有安装包，要等 CI 编完；只改文档的 PR 不出包。"
}

/** 一页的外壳：可折叠标题、下拉刷新、整列滚动。 */
@Composable
private fun WatchPage(title: String, onBack: () -> Unit, refreshing: Boolean, onRefresh: () -> Unit, content: @Composable () -> Unit) {
    CommunityPage(title = title, onBack = onBack, edgeToEdgeBottom = true) { top ->
        AppPullToRefresh(
            isRefreshing = refreshing,
            onRefresh = onRefresh,
            scrollBehavior = LocalCommunityBarScroll.current,
            topPadding = top,
            indicateBackgroundLoad = false,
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
        tint = MiuixTheme.colorScheme.onSurfaceVariantSummary.copy(alpha = 0.6f),
        modifier = Modifier.padding(start = 4.dp).size(20.dp),
    )
}

@Composable
private fun StateText(state: CheckState) {
    val colors = SemanticColors.current
    val (text, color) = when (state) {
        CheckState.FAILED -> "没过" to colors.danger.foreground
        CheckState.RUNNING -> "在跑" to colors.warning.foreground
        CheckState.PASSED -> "通过" to colors.success.foreground
        CheckState.SKIPPED -> "跳过" to MiuixTheme.colorScheme.onSurfaceVariantSummary
    }
    Text(text, style = MiuixTheme.textStyles.footnote1, fontWeight = FontWeight.Medium, color = color)
}

@Composable
private fun Hint(text: String, color: Color = MiuixTheme.colorScheme.onSurfaceVariantSummary) {
    Text(
        text,
        style = MiuixTheme.textStyles.footnote1,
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
fun prErrorText(e: Exception, action: String): String = when {
    e is GithubApiException && e.rateLimited -> "GitHub 限制了查询次数，过一会儿再试；登录 GitHub 账号后次数会多很多"
    e is GithubApiException && e.statusCode == 404 -> "GitHub 上没有找到"
    e is GithubApiException -> "GitHub 响应 ${e.statusCode}，请稍后再试"
    else -> FriendlyError.of(e, action)
}
