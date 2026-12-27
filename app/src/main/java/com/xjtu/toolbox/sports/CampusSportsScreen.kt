package com.xjtu.toolbox.sports

import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalContext
import com.xjtu.toolbox.account.AccountContext
import com.xjtu.toolbox.auth.SiteSession
import com.xjtu.toolbox.fitness.CampusSportsSource
import com.xjtu.toolbox.fitness.FitnessScore
import com.xjtu.toolbox.fitness.FitnessSource
import com.xjtu.toolbox.fitness.FitnessYear
import com.xjtu.toolbox.fitness.SportsTerm
import com.xjtu.toolbox.termreport.AndroidTermReportEnv
import kotlinx.datetime.LocalDate

@Composable
fun CampusSportsScreen(
    source: CampusSportsSource,
    fitnessSource: FitnessSource,
    accountKey: String,
    onBack: () -> Unit,
    onScoreLoaded: (FitnessYear, FitnessScore) -> Unit,
    onOpenWeb: (String) -> Unit,
    loadTermStart: suspend (SportsTerm) -> LocalDate? = { null },
    runningAccountId: String = accountKey,
    runningWebSession: SiteSession? = null,
) {
    val context = LocalContext.current
    val writeStore = remember(runningAccountId) { SportsWriteStore.forAccount(context, runningAccountId) }
    MobileCampusSportsScreen(
        source, fitnessSource, accountKey, onBack, onScoreLoaded, onOpenWeb, loadTermStart,
        writeStore = writeStore,
        enrollYear = { AndroidTermReportEnv(context).studentYears(AccountContext.activeAccountId)?.grade },
        liveRunScreen = { onClose -> SportsRunWebScreen(runningWebSession, runningAccountId, onClose) },
    )
}
