package com.xjtu.toolbox.sports

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Campaign
import androidx.compose.material.icons.outlined.AttachFile
import com.xjtu.toolbox.fitness.*
import com.xjtu.toolbox.ui.components.EmptyState
import com.xjtu.toolbox.platform.qrCodeModules
import com.xjtu.toolbox.ui.components.CodeMatrixView
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import io.ktor.http.URLProtocol
import io.ktor.http.Url
import top.yukonga.miuix.kmp.basic.*
import top.yukonga.miuix.kmp.theme.MiuixTheme

internal fun LazyListScope.sportsFitnessNotices(rows: List<SportsFitnessRecord>, target: SportsDestination.Notices, vm: CampusSportsViewModel) {
    if (rows.isEmpty()) item { EmptyState("暂无体测公告") }
    else item { SportsSectionTitle("学校公告") }
    itemsIndexed(rows) { _, row -> SportsChoice(row.title, row.summary, { vm.open(SportsDestination.Notice(row.id)) }, icon = Icons.Outlined.Campaign) }
    if (target.page > 1) item { TextButton("上一页", { vm.open(target.copy(page = target.page - 1), replace = true) }) }
    if (rows.size >= 10) item { TextButton("下一页", { vm.open(target.copy(page = target.page + 1), replace = true) }) }
}

@Composable
internal fun SportsDocument(document: SportsFitnessDocument, onOpenWeb: (String) -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        SportsFields(document.information.fields, document.information.title)
        if (document.links.isNotEmpty()) SportsSectionTitle("相关附件")
        document.links.forEachIndexed { index, raw ->
            val url = runCatching { Url(raw) }.getOrNull()
            if (url != null && url.protocol == URLProtocol.HTTPS && url.user == null && url.password == null && url.host.isNotBlank()) {
                SportsChoice("附件 / 链接 ${index + 1}", url.segments.lastOrNull().orEmpty(), { onOpenWeb(raw) }, icon = Icons.Outlined.AttachFile)
            }
        }
    }
}

@Composable
internal fun SportsQrCode(value: String) {
    val matrix = remember(value) { qrCodeModules(value) }
    SportsCard {
        Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(12.dp)) {
            if (matrix != null) CodeMatrixView(matrix, quietZoneModules = 1, modifier = Modifier
                .sizeIn(maxWidth = 280.dp, maxHeight = 280.dp).fillMaxWidth().aspectRatio(1f)
                .semantics { contentDescription = "体测二维码" })
            else Text("二维码生成失败，请刷新后重试。")
            Text("学号：$value", style = MiuixTheme.textStyles.body2)
        }
    }
}
