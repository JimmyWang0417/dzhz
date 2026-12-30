package com.xjtu.toolbox.community

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.async
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.launch
import kotlin.time.Clock
import com.xjtu.toolbox.community.l10n.CommunityStrings
import com.xjtu.toolbox.community.l10n.CommunityStringsTable
import com.xjtu.toolbox.l10n.AppLocale
import com.xjtu.toolbox.l10n.ResolvedLanguage
import com.xjtu.toolbox.l10n.UiText
import com.xjtu.toolbox.platform.Log
import com.xjtu.toolbox.platform.classifyNetworkFailure

/** 帖子详情：主帖、楼层、楼中楼的读取和各种操作；提交中的回复、点赞不随旋转屏幕丢失。 */
class DiscussionDetailViewModel(
    initial: GithubDiscussion,
    private val repo: GithubDiscussionsRepository,
    forum: DiscussionsViewModel? = null,
) : ViewModel() {
    private val postReactions = forum?.reactions ?: ReactionSender(repo, viewModelScope) { _, _ -> }
    private var post by mutableStateOf(initial)
    var discussion: GithubDiscussion
        get() = post.copy(reactions = postReactions.current(post.id, post.reactions))
        private set(value) { post = value }

    private val commentReactions = ReactionSender(repo, viewModelScope) { id, reactions ->
        findComment(id)?.let { patchComment(it.copy(reactions = reactions)) }
    }
    val loader = DiscussionCommentsLoader(viewModelScope) { cursor ->
        readComments { repo.comments(initial.id, cursor) }
    }
    /** 最近一次失败的说明，界面显示几秒后清掉。 */
    var message by mutableStateOf<String?>(null)
    /** 各楼的楼中楼。放在这里而不是楼层的组合里：楼层滚出屏幕会被回收，展开状态和进行中的请求不能跟着没 */
    private val floorReplies = mutableMapOf<String, FloorReplies>()

    fun replies(comment: GithubDiscussionComment): FloorReplies = floorReplies.getOrPut(comment.id) {
        FloorReplies(viewModelScope, comment.previewReplies) { cursor ->
            readComments { repo.replies(comment.id, cursor) }
        }
    }
    /** 刚发了新楼：拉完以后滚到最后一楼。 */
    var scrollToEnd by mutableStateOf(false)
    private val deletedChannel = Channel<Unit>(Channel.CONFLATED)
    val deleted = deletedChannel.receiveAsFlow()
    private var loadedAt = 0L

    /** 整帖以哪一次读取为准，比它早发出的结果晚到了也不用。 */
    private var latestDetailRead = 0L

    init {
        postReactions.track(initial.id, initial.reactions)
        reloadAll()
    }

    private suspend fun readComments(
        load: suspend () -> Result<GithubDiscussionComments>,
    ): Result<GithubDiscussionComments> {
        val read = commentReactions.beginRead()
        fun GithubDiscussionComment.reconciled() = copy(reactions = commentReactions.reconcile(id, reactions, read))
        return load().map { page ->
            val items = page.items.map { floor ->
                floor.reconciled().copy(previewReplies = floor.previewReplies.map { it.reconciled() })
            }
            val latest = (items + items.flatMap { it.previewReplies }).associate { it.id to it.reactions }
            floorReplies.values.forEach { it.syncReactions(latest) }
            page.copy(items = items)
        }
    }

    /** 重新打开同一个帖子：隔了一阵子才重拉。 */
    fun onShown() {
        if (Clock.System.now().toEpochMilliseconds() - loadedAt > 60_000) reloadAll()
    }

    fun reloadAll() {
        loadedAt = Clock.System.now().toEpochMilliseconds()
        loader.fetch(true)
        viewModelScope.launch {
            val read = postReactions.beginRead()
            latestDetailRead = read
            repo.detail(CommunityRepo.OWNER, CommunityRepo.NAME, discussion.number).onSuccess {
                if (read != latestDetailRead) return@onSuccess
                postReactions.receive(it.id, it.reactions, read)
                discussion = it.keepPinned()
            }
        }
    }

    private fun fail(action: (CommunityStringsTable) -> String, error: Throwable) {
        message = failureText(action(CommunityStrings.current), error)
    }

    internal fun moderate(action: (CommunityStringsTable) -> String, call: suspend GithubDiscussionsRepository.() -> Result<Unit>) {
        viewModelScope.launch { repo.call().fold(onSuccess = { reloadAll() }, onFailure = { fail(action, it) }) }
    }

    fun reactDiscussion(content: String) {
        postReactions.toggle(discussion.id, content, discussion.reactions) {
            fail(CommunityStringsTable::actionReact, it)
        }
    }

    fun reactComment(comment: GithubDiscussionComment, content: String) {
        val current = findComment(comment.id) ?: return
        commentReactions.toggle(current.id, content, current.reactions) {
            fail(CommunityStringsTable::actionReact, it)
        }
    }

    /**
     * 投票先改界面再发请求。失败时只在它还是自己改成的样子时撤回：
     * 这期间整帖刷新过，界面上已是服务端的真实状态，不能拿点击前的快照盖回去。
     */
    fun vote(option: GithubPollOption) {
        val before = discussion.poll ?: return
        val optimistic = before.votedFor(option.id)
        discussion = discussion.copy(poll = optimistic)
        viewModelScope.launch {
            repo.vote(option.id).onFailure {
                if (discussion.poll == optimistic) discussion = discussion.copy(poll = before)
                fail(CommunityStringsTable::actionVote, it)
            }
        }
    }

    /** 界面上现在的那一条（楼层、展开的楼中楼、楼中楼预览）。 */
    private fun findComment(id: String): GithubDiscussionComment? =
        loader.state.value.items.firstOrNull { it.id == id }
            ?: floorReplies.values.firstNotNullOfOrNull { floor ->
                floor.loader.state.value.items.firstOrNull { it.id == id } ?: floor.preview.firstOrNull { it.id == id }
            }

    /** 楼层和楼中楼都可能是它：两边都改一遍。 */
    private fun patchComment(comment: GithubDiscussionComment) {
        loader.edited(comment)
        floorReplies.values.forEach { it.edited(comment) }
    }

    /** 某一楼的楼中楼多了、少了一条：改楼层自己的条数，刷新拿到服务端的数以后不会再算一遍。 */
    private fun countReplies(floor: String, change: Int) {
        loader.state.value.items.firstOrNull { it.id == floor }
            ?.let { loader.edited(it.copy(replyCount = (it.replyCount + change).coerceAtLeast(0))) }
    }

    /** 改帖子状态（关闭、锁定、采纳…），成功后整帖重拉拿最新权限。 */
    fun moderate(action: String, call: suspend GithubDiscussionsRepository.() -> Result<Unit>) {
        viewModelScope.launch { repo.call().fold(onSuccess = { reloadAll() }, onFailure = { message = failureText(action, it) }) }
    }

    fun minimize(comment: GithubDiscussionComment, classifier: String) = viewModelScope.launch {
        repo.minimize(comment.id, classifier).fold(
            onSuccess = { patchComment((findComment(comment.id) ?: comment).copy(minimizedReason = classifier, canMinimize = false, canUnminimize = true)) },
            onFailure = { fail(CommunityStringsTable::actionMinimize, it) },
        )
    }

    fun unminimize(comment: GithubDiscussionComment) = viewModelScope.launch {
        repo.unminimize(comment.id).fold(
            onSuccess = { patchComment((findComment(comment.id) ?: comment).copy(minimizedReason = null, canMinimize = true, canUnminimize = false)) },
            onFailure = { fail(CommunityStringsTable::actionUnminimize, it) },
        )
    }

    fun deleteComment(comment: GithubDiscussionComment) = viewModelScope.launch {
        repo.deleteComment(comment.id).fold(
            onSuccess = {
                val topLevel = loader.state.value.items.any { it.id == comment.id }
                loader.deleted(comment.id)
                if (topLevel) discussion = discussion.copy(comments = (discussion.comments - 1).coerceAtLeast(0))
                else floorReplies.filter { (_, floor) -> floor.deleted(comment.id) }.keys.forEach { countReplies(it, -1) }
            },
            onFailure = { fail(CommunityStringsTable::actionDelete, it) },
        )
    }

    fun deleteDiscussion() = viewModelScope.launch {
        repo.deleteDiscussion(discussion.id).fold(onSuccess = { deletedChannel.send(Unit) }, onFailure = { fail(CommunityStringsTable::actionDelete, it) })
    }

    /** 底部输入框正在发的正文（null = 没在发）。放在这里，页面重建后照样挡住重复发送。 */
    var sendingReply by mutableStateOf<String?>(null); private set
    /** 发成功、输入框还没清掉的那条正文。 */
    var sentReply by mutableStateOf<String?>(null); private set
    var replyErrorText by mutableStateOf<UiText?>(null); private set
    val replyError: String? get() = replyErrorText?.resolve()

    fun sendReply(target: EditorTarget, body: String) {
        if (sendingReply != null || body.isBlank()) return
        sendingReply = body
        replyErrorText = null
        viewModelScope.launch {
            doSubmit(target, null, body).fold(
                onSuccess = { sentReply = body },
                onFailure = { e ->
                    val detail = (e as? GithubDiscussionException)?.message
                    replyErrorText = UiText.dynamic { lang ->
                        val s = CommunityStrings.of(lang)
                        if (detail != null) s.submitFailedWithReason(detail) else s.submitFailedNetwork
                    }
                },
            )
            sendingReply = null
        }
    }

    fun consumeSentReply() { sentReply = null }
    fun clearReplyError() { replyErrorText = null }

    /** 编辑页提交：回帖、回复某楼、编辑回复、编辑主帖。在本作用域里跑，编辑页被重建也不会打断。 */
    suspend fun submit(target: EditorTarget, title: String?, body: String): Result<Unit> =
        viewModelScope.async { doSubmit(target, title, body) }.await()

    private suspend fun doSubmit(target: EditorTarget, title: String?, body: String): Result<Unit> = when (target) {
        EditorTarget.NewComment, is EditorTarget.Quote -> repo.reply(discussion.id, body).map {
            discussion = discussion.copy(comments = discussion.comments + 1)
            loader.fetch(true)
            scrollToEnd = true
        }
        is EditorTarget.ReplyTo -> repo.replyToComment(discussion.id, target.comment.id, body).map {
            countReplies(target.comment.id, 1)
            // 展开这一楼并重拉，新回复立刻能看到
            replies(target.comment).expand()
        }
        is EditorTarget.EditComment -> {
            val read = commentReactions.beginRead()
            repo.editComment(target.comment.id, body).map {
                patchComment(it.copy(reactions = commentReactions.reconcile(it.id, it.reactions, read)))
            }
        }
        EditorTarget.EditDiscussion -> {
            val read = postReactions.beginRead()
            repo.edit(discussion.id, title.orEmpty(), body).map {
                postReactions.receive(it.id, it.reactions, read)
                // 还没回来的刷新可能是编辑之前的内容
                latestDetailRead = read
                discussion = it.keepPinned()
            }
        }
    }

    /** 单帖接口不带置顶（GitHub 的 Discussion 没有这个字段，只有仓库级 pinnedDiscussions），沿用列表里的。 */
    private fun GithubDiscussion.keepPinned() = copy(pinned = discussion.pinned)
}

/** 失败提示：带上 GitHub 返回的原因（权限 / 限流 / 网络），并写日志。 */
fun failureText(action: String, error: Throwable, language: ResolvedLanguage = AppLocale.current): String {
    Log.w("Community", "$action failed", error)
    val strings = CommunityStrings.of(language)
    val reason = when (error) {
        is GithubSignedOutException -> strings.errGithubSignedOut
        is GithubApiException -> when {
            error.rateLimited -> strings.errGithubRateLimited
            error.statusCode == 401 -> strings.errGithubUnauthorized
            error.statusCode == 403 -> strings.errGithubForbidden
            else -> strings.errGithubHttpStatus(error.statusCode)
        }
        is GithubDiscussionException -> error.message
        // 网络失败放最后：when 的 subject 是异常，条件分支放不进来。
        else -> if (classifyNetworkFailure(error) != null) strings.errNetworkUnavailable else null
    }
    return if (reason.isNullOrBlank()) strings.actionFailed(action) else strings.actionFailedWithReason(action, reason)
}
