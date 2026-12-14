package com.xjtu.toolbox.web

import androidx.compose.runtime.Composable
import com.xjtu.toolbox.archive.ArchiveImportDialog

/** 导入弹窗：三端同一个 [ArchiveImportDialog]，这里只把 [WebArchiveActions] 的两份差异接上去。 */
@Composable
internal fun WebArchiveImportDialog(archive: WebArchiveActions) {
    ArchiveImportDialog(
        mergeDiff = archive.mergePlan?.plan?.diff,
        mirrorDiff = archive.mirrorPlan?.plan?.diff,
        note = null,
        busy = false,
        onNeedMirror = {},
        onImport = { mode ->
            archive.mode = mode
            archive.confirm()
        },
        onCancel = { archive.cancel() },
    )
}
