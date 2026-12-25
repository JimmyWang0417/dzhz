package com.xjtu.toolbox.fitness

/** The sports portal shares the fitness CAS session, but has separate course/run contracts. */
@kotlinx.serialization.Serializable
data class SportsTerm(val id: String, val name: String, val current: Boolean = false)
@kotlinx.serialization.Serializable
data class SportsField(val label: String, val value: String)
@kotlinx.serialization.Serializable
data class SportsInformation(val title: String, val fields: List<SportsField>, val runCounts: SportsRunCounts? = null)

enum class SportsCourseList { MINE, AVAILABLE, NEXT_TERM, FAVORITES }
enum class SportsCourseAction { ENROLLMENT, FAVORITE }

data class SportsCourse(
    val id: String,
    val name: String,
    val teacher: String,
    val time: String,
    val address: String,
    val quota: String,
)

data class SportsCourses(
    val terms: List<SportsTerm>,
    val termId: String,
    val items: List<SportsCourse>,
)

data class SportsCourseDetail(
    val course: SportsCourse,
    val termId: String,
    val fields: List<SportsField>,
    val buttonName: String,
    val buttonDescription: String,
    val buttonCode: String,
    val canSubmit: Boolean,
    val requiresPassCode: Boolean,
    val favorite: Boolean,
    val canFavorite: Boolean,
)

@kotlinx.serialization.Serializable
data class SportsRunRecord(
    val id: String,
    val year: String,
    val title: String,
    val fields: List<SportsField>,
    val kind: SportsRunKind? = null,
    val monthLabel: String = "",
    val dayLabel: String = "",
    val count: Int? = null,
    val detailAvailable: Boolean = true,
)

@kotlinx.serialization.Serializable
data class SportsRunRecords(
    val summary: List<SportsField>,
    val items: List<SportsRunRecord>,
    val page: Int,
    val hasMore: Boolean,
)

/** A write may have reached the server. Refresh the record before attempting another write. */
class SportsWriteUncertainException(cause: Throwable) :
    Exception("操作结果尚未确认，请先刷新学校记录，确认后再操作。", cause),
    com.xjtu.toolbox.error.UserFacingFailure

interface CampusSportsSource {
    suspend fun fitnessModules(): List<SportsFitnessModule>
    suspend fun fitnessNotices(page: Int): List<SportsFitnessRecord>
    suspend fun fitnessNotice(id: String): SportsFitnessDocument
    suspend fun graduationScore(): SportsInformation
    suspend fun fitnessQrCode(): String
    suspend fun fitnessItem(year: String, item: Int): SportsInformation
    suspend fun fitnessModuleUrl(module: SportsFitnessModule): String
    suspend fun courses(termId: String, list: SportsCourseList): SportsCourses
    suspend fun course(id: String, termId: String): SportsCourseDetail
    suspend fun courseScore(id: String, termId: String): SportsInformation
    suspend fun courseAction(detail: SportsCourseDetail, action: SportsCourseAction, passCode: String)
    suspend fun runTerms(records: Boolean = false): List<SportsTerm>
    suspend fun runScore(termId: String): SportsInformation
    suspend fun runRecords(termId: String, page: Int): SportsRunRecords
    suspend fun runDetail(record: SportsRunRecord): SportsInformation
    suspend fun runRules(): SportsInformation
}

data class SportsFitnessModule(val id: String, val name: String, val url: String, val message: String)
data class SportsFitnessRecord(val id: String, val title: String, val summary: String)
data class SportsFitnessDocument(val information: SportsInformation, val links: List<String> = emptyList())
