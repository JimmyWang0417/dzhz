package com.xjtu.toolbox.settings

import com.xjtu.toolbox.platform.showFailure
import com.xjtu.toolbox.ui.components.LocalLegacyWallpaperTouch
import com.xjtu.toolbox.ui.components.LocalSystemWallpaperAvailable
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Image
import androidx.compose.material.icons.filled.Tune
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import io.github.dzhz.ui.overlay.RoundDialog
import kotlin.math.roundToInt
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import io.github.dzhz.ui.platform.decodeImage
import io.github.dzhz.ui.platform.decodeImageSize
import com.xjtu.toolbox.settings.SettingsColors.Purple as cPurple
import io.github.dzhz.ui.background.encodeHeroImage
import io.github.dzhz.ui.lists.ArrowPreference
import com.xjtu.toolbox.ui.components.rememberHeroImagePicker
import io.github.dzhz.ui.background.ImageCropContent
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.platform.LocalWindowInfo
import kotlin.io.encoding.Base64
import kotlin.io.encoding.ExperimentalEncodingApi
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import io.github.dzhz.ui.overlay.AppDropdownPreference
import com.xjtu.toolbox.settings.l10n.SettingsStrings

@OptIn(ExperimentalEncodingApi::class)
@Composable
internal fun HomeBackgroundPreference(store: SettingsStore, startAction: @Composable () -> Unit) {
    val strings = SettingsStrings.current
    var mode by remember(HomeLayoutRevision.current) { mutableStateOf(store.homeBackground) }
    // 旧的「主题色 / 主题色渐变」两档已删：存档里还是这两个值时归一到「默认」。
    LaunchedEffect(Unit) {
        if (store.homeBackground !in setOf("solid", "image", "system")) {
            store.homeBackground = "solid"
            HomeLayoutRevision.bump()
        }
    }
    val scope = rememberCoroutineScope()
    var cropSource by remember { mutableStateOf<ImageBitmap?>(null) }
    var busy by remember { mutableStateOf(false) }
    val pickImage = rememberHeroImagePicker { bytes ->
        scope.launch {
            cropSource = withContext(Dispatchers.Default) {
                decodeImageSize(bytes)?.let { decodeImage(bytes, it, maxDim = 2048) }
            }
            if (cropSource == null) showFailure(SettingsStrings.current.wallpaperUnreadable)
        }
    }
    val systemAvailable = LocalSystemWallpaperAvailable.current
    val modes = if (systemAvailable) listOf("solid", "image", "system") else listOf("solid", "image")
    AppDropdownPreference(
        title = strings.homeBackgroundTitle,
        items = listOf(
            if (com.xjtu.toolbox.ui.skin.AppSkins.current?.look?.wallpaper != null) strings.colorSourceSkin else strings.optionDefault,
            strings.homeBackgroundCustomImage,
        ) + if (systemAvailable) listOf(strings.homeBackgroundSystemWallpaper) else emptyList(),
        selectedIndex = modes.indexOf(mode).coerceAtLeast(0),
        summary = if (LocalLegacyWallpaperTouch.current) {
            strings.homeBackgroundLegacyTouchWarning
        } else null,
        startAction = startAction,
        onSelectedIndexChange = { index ->
            if (modes[index] == "image") pickImage()
            else {
                mode = modes[index]
                store.homeBackground = mode
                HomeLayoutRevision.bump()
            }
        },
    )
    if (mode == "image") {
        ArrowPreference(
            title = strings.homeBackgroundChangeImage,
            startAction = { SettingsIcon(Icons.Default.Image, cPurple) },
            onClick = pickImage,
        )
        var blur by remember { mutableStateOf(store.homeWallpaperBlur) }
        // 只有「模糊程度」一条：亮度已经删了（壁纸的明暗交给「背景不透明度」，
        // 两张滑条调的是同一件事，留着只会互相抵消；见 SettingsStore.homeWallpaperBlur 的说明）
        SettingsSliderRow(
            title = strings.wallpaperBlurTitle,
            valueText = if (blur == 0) strings.optionNone else "$blur dp",
            value = blur.toFloat(),
            range = SettingsStore.HERO_IMAGE_BLUR_MIN.toFloat()..SettingsStore.HERO_IMAGE_BLUR_MAX.toFloat(),
            icon = Icons.Default.Tune,
            color = cPurple,
            onChange = {
                blur = it.roundToInt()
                store.homeWallpaperBlur = blur
            },
            // 和圆角那条一样：拖的时候只写盘，松手才让首页重读一次（逐帧 bump 会整页重组）
            onValueChangeFinished = { HomeLayoutRevision.bump() },
            // 拖的时候首页跟着变，抽屉只留这根滑条
            livePreview = { HomeLayoutRevision.bump() },
        )
    }
    val source = cropSource
    if (source != null) {
        val window = LocalWindowInfo.current.containerSize
        RoundDialog(show = true, title = strings.homeBackgroundCropTitle, onDismissRequest = { if (!busy) cropSource = null }) {
            ImageCropContent(
                image = source, busy = busy, aspect = window.width.toFloat() / window.height.coerceAtLeast(1), maxOutput = 1600,
                onCancel = { cropSource = null },
                onCrop = { cropped ->
                    busy = true
                    scope.launch {
                        val encoded = withContext(Dispatchers.Default) { encodeHeroImage(cropped) }
                        busy = false
                        if (encoded != null) {
                            store.homeWallpaperImage = Base64.Default.encode(encoded)
                            store.homeBackground = "image"
                            mode = "image"
                            cropSource = null
                            HomeLayoutRevision.bump()
                        } else showFailure(SettingsStrings.current.wallpaperSaveFailed)
                    }
                },
            )
        }
    }
}
