package com.xjtu.toolbox.account

import androidx.compose.foundation.layout.Row
import io.github.dzhz.ui.controls.ButtonPhase
import io.github.dzhz.ui.controls.Text
import io.github.dzhz.ui.feedback.LoadingArc
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.unit.dp
import com.xjtu.toolbox.account.l10n.AccountStrings
import com.xjtu.toolbox.ui.l10n.CommonStrings
import io.github.dzhz.ui.platform.BackHandler
import io.github.dzhz.ui.background.ImageCropContent
import io.github.dzhz.ui.controls.PillButton
import io.github.dzhz.ui.overlay.RoundDialog
import kotlinx.coroutines.launch

const val PROFILE_AVATAR_DECODE_EDGE = 2048
const val PROFILE_AVATAR_EDGE = 512
const val PROFILE_AVATAR_JPEG_QUALITY = 92

/** The containing profile gives the picker and any outstanding edits the same account lifetime. */
@Composable
private fun <Selection : Any> rememberProfileAvatarEditor(
    hasCustomAvatar: Boolean,
    isCurrent: () -> Boolean,
    rememberPicker: @Composable ((Selection) -> Unit) -> (() -> Unit),
    decode: suspend (Selection) -> ImageBitmap?,
    save: suspend (ImageBitmap) -> Unit,
    restore: suspend () -> Unit,
    blocked: () -> Unit = {},
): () -> Unit {
    val strings = AccountStrings.current
    val commonStrings = CommonStrings.current
    val scope = rememberCoroutineScope()
    var selected by remember { mutableStateOf<Selection?>(null) }
    var showActions by remember { mutableStateOf(false) }
    var saving by remember { mutableStateOf(false) }
    val pick = rememberPicker { image ->
        if (isCurrent() && !saving) selected = image
    }
    fun dismiss() {
        if (!saving) showActions = false
    }
    if (showActions) {
        BackHandler { dismiss() }
        RoundDialog(
            show = true,
            title = strings.avatarDialogTitle,
            summary = if (hasCustomAvatar) strings.avatarDialogSummaryCustom else strings.avatarDialogSummaryDefault,
            onDismissRequest = ::dismiss,
        ) {
            Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                PillButton(
                    text = strings.avatarPickFromAlbum,
                    phase = if (saving) ButtonPhase.Busy else ButtonPhase.Idle,
                    busyText = strings.avatarProcessing,
                    onClick = { if (!saving && isCurrent()) pick() },
                    modifier = Modifier.fillMaxWidth(),
                    primary = true,
                )
                Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(12.dp)) {
                    if (hasCustomAvatar) PillButton(
                        text = strings.avatarRestoreDefault,
                        danger = true, tonal = true,
                        onClick = {
                            if (!saving && isCurrent()) {
                                showActions = false
                                saving = true
                                scope.launch {
                                    try {
                                        restore()
                                    } finally {
                                        saving = false
                                    }
                                }
                            }
                        },
                        modifier = Modifier.weight(1f),
                    )
                    PillButton(text = commonStrings.cancel, onClick = ::dismiss, modifier = Modifier.weight(1f))
                }
            }
        }
    }

    selected?.let { selection ->
        var source by remember(selection) { mutableStateOf<ImageBitmap?>(null) }
        var failed by remember(selection) { mutableStateOf(false) }
        LaunchedEffect(selection) {
            val decoded = decode(selection)
            if (isCurrent()) {
                source = decoded
                failed = decoded == null
            } else selected = null
        }
        val cancel = { selected = null }
        BackHandler { cancel() }
        RoundDialog(show = true, title = strings.avatarCropTitle, onDismissRequest = cancel) {
            val bitmap = source
            when {
                failed -> Text(strings.avatarDecodeFailed)
                bitmap == null -> LoadingArc(size = 24.dp)
                else -> ImageCropContent(
                    image = bitmap,
                    busy = false,
                    aspect = 1f,
                    circular = true,
                    maxOutput = PROFILE_AVATAR_EDGE,
                    onCancel = cancel,
                    onCrop = { cropped ->
                        selected = null
                        if (!saving && isCurrent()) {
                            saving = true
                            scope.launch {
                                try {
                                    save(cropped)
                                } finally {
                                    saving = false
                                    showActions = false
                                }
                            }
                        }
                    },
                )
            }
        }
    }

    return {
        if (!isCurrent()) blocked()
        else if (!saving && selected == null) {
            if (hasCustomAvatar) showActions = true else pick()
        }
    }
}

class ProfileCustomAvatar(val image: ImageBitmap?)

class ProfileAvatarState(val image: ImageBitmap?, val version: Int, val edit: () -> Unit)

@Composable
fun <Selection : Any> rememberProfileAvatar(
    defaultPortrait: ImageBitmap?,
    isCurrent: () -> Boolean,
    rememberPicker: @Composable ((Selection) -> Unit) -> (() -> Unit),
    decode: suspend (Selection) -> ImageBitmap?,
    readCustom: suspend () -> ProfileCustomAvatar?,
    writeCustom: suspend (ImageBitmap) -> Boolean,
    removeCustom: suspend () -> Boolean,
    blocked: () -> Unit = {},
): ProfileAvatarState {
    var custom by remember { mutableStateOf<ProfileCustomAvatar?>(null) }
    var version by remember { mutableIntStateOf(0) }
    var loaded by remember { mutableStateOf(false) }
    var pendingEdit by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) {
        if (isCurrent()) {
            val persisted = readCustom()
            if (version == 0 && isCurrent()) custom = persisted
        }
        loaded = true
    }
    val edit = rememberProfileAvatarEditor(
        hasCustomAvatar = custom != null,
        isCurrent = isCurrent,
        rememberPicker = rememberPicker,
        decode = decode,
        save = { image ->
            if (writeCustom(image) && isCurrent()) {
                version++
                custom = ProfileCustomAvatar(image)
            }
        },
        restore = {
            if (removeCustom() && isCurrent()) {
                version++
                custom = null
            }
        },
        blocked = blocked,
    )
    val latestEdit by rememberUpdatedState(edit)
    LaunchedEffect(loaded, pendingEdit) {
        if (loaded && pendingEdit) {
            pendingEdit = false
            latestEdit()
        }
    }
    return ProfileAvatarState(custom?.image ?: defaultPortrait, version) {
        if (!isCurrent() || loaded) edit() else pendingEdit = true
    }
}
