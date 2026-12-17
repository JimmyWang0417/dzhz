package com.xjtu.toolbox.termreport

import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalContext
import com.xjtu.toolbox.nav.AppRoute

@Composable
fun TermReportScreen(onBack: () -> Unit, onNavigate: (AppRoute) -> Unit) {
    val context = LocalContext.current
    val env = remember(context) { AndroidTermReportEnv(context) }
    TermReportPage(
        env = env,
        onBack = onBack,
        onNavigate = onNavigate,
        logoDataUri = { TermReportExport.logoDataUri(context) },
        showDebugExamples = com.xjtu.toolbox.BuildConfig.DEBUG,
    ) { report, busy, onRefresh, onLoad ->
        AndroidReportViewer(report, busy, onRefresh, onLoad)
    }
}
