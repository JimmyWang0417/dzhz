package com.xjtu.toolbox.sports

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import io.github.dzhz.ui.feedback.ErrorState
import io.github.dzhz.ui.media.CodePlate
import io.github.dzhz.ui.controls.PillButton
import io.github.dzhz.ui.theme.DzhzTheme
import io.github.dzhz.ui.controls.Text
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
import androidx.compose.material.icons.outlined.AttachFile
import com.xjtu.toolbox.fitness.*
import io.github.dzhz.ui.feedback.EmptyState
import com.xjtu.toolbox.util.QrBitmap
import com.xjtu.toolbox.app.l10n.AppStrings

internal fun LazyListScope.sportsFitnessNotices(rows: List<SportsFitnessRecord>, target: SportsDestination.Notices, vm: CampusSportsViewModel) {
    if (rows.isEmpty()) item { EmptyState(AppStrings.current.sportsFitnessNoticesEmpty) }
    else item { SportsSectionTitle(AppStrings.current.sportsFitnessSchoolNotices) }
    itemsIndexed(rows) { _, row -> SportsChoice(row.title, row.summary, { vm.open(SportsDestination.Notice(row.id)) }) }
    val hasPrevious = target.page > 1
    val hasNext = rows.size >= 10
    if (hasPrevious || hasNext) item {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            if (hasPrevious) PillButton(AppStrings.current.sportsFitnessPrevPage, { vm.open(target.copy(page = target.page - 1), replace = true) }, Modifier.weight(1f), small = true)
            if (hasNext) PillButton(AppStrings.current.sportsFitnessNextPage, { vm.open(target.copy(page = target.page + 1), replace = true) }, Modifier.weight(1f), small = true)
        }
    }
}

@Composable
internal fun SportsDocument(document: SportsFitnessDocument, onOpenWeb: (String) -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        SportsFields(document.information.fields, document.information.title)
        if (document.links.isNotEmpty()) SportsSectionTitle(AppStrings.current.sportsFitnessAttachments)
        document.links.forEachIndexed { index, raw ->
            val url = android.net.Uri.parse(raw)
            if (url.scheme == "https" && !url.host.isNullOrBlank()) {
                SportsChoice(AppStrings.current.sportsFitnessAttachmentIdx(index + 1), url.lastPathSegment.orEmpty(), { onOpenWeb(raw) }, icon = Icons.Outlined.AttachFile)
            }
        }
    }
}

@Composable
internal fun SportsQrCode(value: String) {
    val bitmap = remember(value) { QrBitmap.generate(value, 640)?.asImageBitmap() }
    if (bitmap == null) return ErrorState(AppStrings.current.sportsFitnessQrFailed, compact = true)
    Box(Modifier.fillMaxWidth(), Alignment.Center) {
        CodePlate(value) {
            Image(bitmap, AppStrings.current.sportsTitleQrcode, Modifier.size(240.dp))
            Text(AppStrings.current.sportsFitnessStudentId(value), style = DzhzTheme.type.small)
        }
    }
}
