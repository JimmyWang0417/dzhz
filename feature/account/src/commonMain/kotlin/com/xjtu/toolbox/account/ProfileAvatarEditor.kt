package com.xjtu.toolbox.account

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
import com.xjtu.toolbox.platform.BackHandler
import com.xjtu.toolbox.ui.components.ImageCropContent
import com.xjtu.toolbox.ui.overlay.MorphDialog
import kotlinx.coroutines.launch
import top.yukonga.miuix.kmp.basic.ButtonDefaults
import top.yukonga.miuix.kmp.basic.CircularProgressIndicator
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.basic.TextButton
import top.yukonga.miuix.kmp.overlay.OverlayDialog
import top.yukonga.miuix.kmp.theme.MiuixTheme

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
        OverlayDialog(
            show = true,
            title = "更换头像",
            summary = if (hasCustomAvatar) "只保存在本机，不会修改学校系统里的照片。可重新选择，或恢复为证件照。"
                else "默认使用学工系统证件照。换成自己的图片只在本机生效，不会修改学校系统里的照片。",
            onDismissRequest = ::dismiss,
        ) {
            Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                TextButton(
                    text = if (saving) "处理中…" else "从相册选择",
                    onClick = { if (!saving && isCurrent()) pick() },
                    modifier = Modifier.fillMaxWidth(),
                    colors = ButtonDefaults.textButtonColorsPrimary(),
                )
                if (hasCustomAvatar) {
                    TextButton(
                        text = "恢复默认头像",
                        colors = ButtonDefaults.textButtonColors(
                            color = MiuixTheme.colorScheme.error.copy(alpha = 0.10f),
                            textColor = MiuixTheme.colorScheme.error,
                        ),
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
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
                TextButton(text = "取消", onClick = ::dismiss, modifier = Modifier.fillMaxWidth())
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
        MorphDialog(show = true, title = "调整头像", onDismissRequest = cancel) {
            val bitmap = source
            when {
                failed -> Text("这张图片读不出来，换一张试试")
                bitmap == null -> com.xjtu.toolbox.ui.components.LoadingState(compact = true)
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
