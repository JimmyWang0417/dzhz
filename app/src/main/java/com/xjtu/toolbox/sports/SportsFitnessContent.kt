package com.xjtu.toolbox.sports

import com.xjtu.toolbox.ui.components.TextLinkDefaults
import com.xjtu.toolbox.ui.components.TextLink
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.unit.dp
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Campaign
import androidx.compose.material.icons.outlined.AttachFile
import com.xjtu.toolbox.fitness.*
import com.xjtu.toolbox.ui.components.EmptyState
import com.xjtu.toolbox.util.QrBitmap
import top.yukonga.miuix.kmp.basic.*
import top.yukonga.miuix.kmp.theme.MiuixTheme

internal fun LazyListScope.sportsFitnessNotices(rows: List<SportsFitnessRecord>, target: SportsDestination.Notices, vm: CampusSportsViewModel) {
    if (rows.isEmpty()) item { EmptyState("暂无体测公告") }
    else item { SportsSectionTitle("学校公告") }
    itemsIndexed(rows) { _, row -> SportsChoice(row.title, row.summary, { vm.open(SportsDestination.Notice(row.id)) }, icon = Icons.Outlined.Campaign) }
    val hasPrevious = target.page > 1
    val hasNext = rows.size >= 10
    if (hasPrevious || hasNext) item {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            if (hasPrevious) TextLink("上一页", { vm.open(target.copy(page = target.page - 1), replace = true) },
                modifier = Modifier.weight(1f), contentPadding = TextLinkDefaults.TouchPadding)
            if (hasNext) TextLink("下一页", { vm.open(target.copy(page = target.page + 1), replace = true) },
                modifier = Modifier.weight(1f), contentPadding = TextLinkDefaults.TouchPadding)
        }
    }
}

@Composable
internal fun SportsDocument(document: SportsFitnessDocument, onOpenWeb: (String) -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        SportsFields(document.information.fields, document.information.title)
        if (document.links.isNotEmpty()) SportsSectionTitle("相关附件")
        document.links.forEachIndexed { index, raw ->
            val url = android.net.Uri.parse(raw)
            if (url.scheme == "https" && !url.host.isNullOrBlank()) {
                SportsChoice("附件 / 链接 ${index + 1}", url.lastPathSegment.orEmpty(), { onOpenWeb(raw) }, icon = Icons.Outlined.AttachFile)
            }
        }
    }
}

@Composable
internal fun SportsQrCode(value: String) {
    val bitmap = remember(value) { QrBitmap.generate(value, 640)?.asImageBitmap() }
    SportsCard {
        Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(12.dp)) {
            if (bitmap != null) Image(bitmap, "体测二维码", Modifier.sizeIn(maxWidth = 280.dp, maxHeight = 280.dp).fillMaxWidth().aspectRatio(1f))
            else Text("二维码生成失败，请刷新后重试。")
            Text("学号：$value", style = MiuixTheme.textStyles.body2)
        }
    }
}
