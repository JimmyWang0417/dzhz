package com.xjtu.toolbox.termreport

import com.xjtu.toolbox.platform.keyValueStore
import com.xjtu.toolbox.util.AppJson
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.datetime.LocalDate
import kotlinx.datetime.toLocalDateTime
import kotlinx.serialization.Serializable
import java.net.HttpURLConnection
import java.net.URL
import kotlin.time.Instant

/**
 * 项目的公开数据（由 `.github/scripts/project_story.py` 生成）：提交、Star、issue、讨论区、发版、参与的人。
 * 时间都是北京时间。
 */
@Serializable
data class ProjectStory(
    /** 数据截至哪天。 */
    val date: String,
    /** 第一次提交的时间（"2026-02-18T23:10"）。 */
    val born: String,
    val firstCommit: String = "",
    val commits: Int = 0,
    val commitDays: Int = 0,
    /** 凌晨 0–5 点的提交数。 */
    val lateCommits: Int = 0,
    /** 每颗星的日期，按先后排。 */
    val stars: List<String> = emptyList(),
    val releases: List<Release> = emptyList(),
    val issues: Int = 0,
    val issuesClosed: Int = 0,
    val firstIssue: IssueRef? = null,
    val hottestIssue: IssueRef? = null,
    val discussions: Int = 0,
    /** 写代码的人（按提交数）、提 issue 和在 issue 里回复的人、在讨论区发帖回帖的人。 */
    val coders: List<Person> = emptyList(),
    val askers: List<Person> = emptyList(),
    val talkers: List<Person> = emptyList(),
) {
    @Serializable
    data class Release(val v: String, val d: String)

    @Serializable
    data class IssueRef(val n: Int, val title: String, val date: String = "", val closeMinutes: Int? = null, val comments: Int = 0)

    @Serializable
    data class Person(val name: String, val n: Int)

    val bornDate get() = LocalDate.parse(born.take(10))
    val people get() = (coders + askers + talkers).map { it.name.lowercase() }.distinct().size

    /** 在写代码、提问题、讨论区里不止一处留下名字的人（小写）。 */
    val multiNames: Set<String>
        get() = listOf(coders, askers, talkers)
            .flatMap { g -> g.map { it.name.lowercase() }.toSet() }
            .groupingBy { it }.eachCount().filterValues { it > 1 }.keys

    /** 要标出来的星星：第 1、10、50、100、200、500 颗里够数的，加上最新一颗（第几颗, 日期）。 */
    fun starMilestones(): List<Pair<Int, LocalDate>> {
        val dates = stars.map(LocalDate::parse)
        return (listOf(1, 10, 50, 100, 200, 500).filter { it < dates.size } + dates.size)
            .filter { it > 0 }.distinct().map { it to dates[it - 1] }
    }

    /** 第一颗星在诞生后第几天（0 = 当天）；还没有星为 null。 */
    fun firstStarGap(): Long? =
        stars.firstOrNull()?.let { LocalDate.parse(it).toEpochDays() - bornDate.toEpochDays() }
}

private val storyStore get() = keyValueStore("project_story")

/** 线上那份和更新清单一起放在 Cloudflare R2（dl.dzhz.top），每次发正式版时由 CI 更新。 */
private const val STORY_URL = "https://dl.dzhz.top/project_story.json"

private val bundledSnapshot: ProjectStory? by lazy {
    runCatching { AppJson.decodeFromString<ProjectStory>(reportAsset("project-story-snapshot.json")) }.getOrNull()
}

/** 随包带的「关于岱宗盒子」快照；不是 internal：App 里的演示报告（TermReportDemo）跨模块读它。 */
fun bundledProjectStory(): ProjectStory? = bundledSnapshot

/** 线上、上次缓存、随包快照三份里取最新的；拉线上最多等几秒，拉不到不影响生成。 */
suspend fun loadProjectStory(refresh: Boolean = true): ProjectStory? = withContext(Dispatchers.IO) {
    fun parse(text: String?) = text?.let { runCatching { AppJson.decodeFromString<ProjectStory>(it) }.getOrNull() }
    val online = if (refresh) runCatching {
        val conn = URL(STORY_URL).openConnection() as HttpURLConnection
        conn.connectTimeout = 4000
        conn.readTimeout = 4000
        try {
            if (conn.responseCode == 200) conn.inputStream.bufferedReader().readText() else null
        } finally {
            conn.disconnect()
        }
    }.getOrNull() else null
    parse(online)?.let { storyStore.putString("json", online!!) }
    listOfNotNull(parse(online), parse(storyStore.getString("json")), bundledProjectStory()).maxByOrNull { it.date }
}
