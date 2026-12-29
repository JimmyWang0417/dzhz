package com.xjtu.toolbox.ui.components

import androidx.compose.foundation.layout.fillMaxSize
import io.github.dzhz.ui.controls.Switch
import io.github.dzhz.ui.overlay.DialogButtons
import io.github.dzhz.ui.controls.PictureChoices
import io.github.dzhz.ui.theme.DzhzTheme
import io.github.dzhz.ui.controls.Text
import io.github.dzhz.ui.media.ScreenPreview
import androidx.compose.ui.unit.DpSize
import androidx.compose.foundation.layout.heightIn
import io.github.dzhz.ui.head.headInk
import io.github.dzhz.ui.head.HeadPainting
import io.github.dzhz.ui.head.HeadImage
import io.github.dzhz.ui.background.ImageCropContent
import io.github.dzhz.ui.background.drawHeroCard
import io.github.dzhz.ui.background.drawHeroGuide
import io.github.dzhz.ui.background.encodeHeroImage
import io.github.dzhz.ui.background.heroFadeMask
import io.github.dzhz.ui.controls.AppColorPicker
import io.github.dzhz.ui.controls.AppFilterChip
import io.github.dzhz.ui.controls.AppSlider
import io.github.dzhz.ui.controls.PillButton
import io.github.dzhz.ui.controls.TextLink
import io.github.dzhz.ui.fields.TextField
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.dp
import io.github.dzhz.ui.platform.decodeImage
import io.github.dzhz.ui.platform.decodeImageSize
import com.xjtu.toolbox.l10n.UiText
import com.xjtu.toolbox.schedule.CourseColors
import com.xjtu.toolbox.settings.SettingsStore
import io.github.dzhz.ui.overlay.RoundSheet
import com.xjtu.toolbox.ui.l10n.CommonStrings
import com.xjtu.toolbox.ui.skin.AppSkins
import io.github.dzhz.ui.skin.skinHeroSubject
import io.github.dzhz.ui.theme.LocalIsDarkTheme
import com.xjtu.toolbox.util.singletonState
import kotlin.io.encoding.Base64
import kotlin.io.encoding.ExperimentalEncodingApi
import kotlin.random.Random
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.datetime.LocalDateTime
import kotlin.math.roundToInt

/** 首页头卡的外观，落盘在 [SettingsStore] 的 `hero_*` 几项；默认值就是随时间和主题变化的自动外观。 */
data class HeroAppearance(
    val palette: String = "auto",
    /**
     * 纯色模式的底色（`#RRGGBB`）；**空串 = 跟随主题色**。
     *
     * 2026-11 维护者要求纯色默认就是主题色：以前这里写死 `#2F7CFF`，选了「纯色」却拿到一个
     * 跟主题毫无关系的蓝。现在没挑过色就跟着 `DzhzTheme.colors.accent` 走，
     * 挑过（取色器拖动或填 Hex）才用它；「跟随主题色」按钮把它清回空串。
     */
    val colorHex: String = "",
    val motion: String = "auto",
    val seed: Int = -1,
    val background: String = "liquid",
    /** 自定义背景裁好的图片（WebP Base64）；空串 = 还没选图。 */
    val imageData: String = "",
    /** 自定义背景的模糊半径（dp）；0 = 不模糊。 */
    val imageBlur: Int = 0,
    /** 自定义背景的亮度（百分比，20..100）；100 = 原图。 */
    val imageBrightness: Int = 100,
    /** 用主题自带的那张头图；为 true 时上面几项都先放着不用，换掉主题头图时再接着用。 */
    val skin: Boolean = false,
) {
    /** 挑过的纯色；null = 没挑过 ⇒ 纯色模式跟随主题色。 */
    val pickedSolidColor: Color? get() = CourseColors.parseHex(colorHex)

    /**
     * 纯色模式实际铺的底色：挑过就用挑的，没挑过就是 [primary]（主题色）。
     *
     * 写成「外面把主题色传进来」而不是在类里读 `DzhzTheme`：这个类要能被单测直接构造，
     * 而且 [applyTo] 那套液体配色也在纯函数里算，读 CompositionLocal 会把它绑死在组合上。
     */
    fun solidColorOn(primary: Color): Color = pickedSolidColor ?: primary


    /** 当前样式：[background]，或主题自带的 `skin`。 */
    val style: String get() = if (skin) "skin" else background

    /** 设置页那一行右侧的摘要：只报样式名（主题自带 / 液体 / 森林 / 像素 / 纯色 / 自定义 / 无）。 */
    val summary: String
        get() {
            val s = CommonStrings.current
            return when (style) {
                "skin" -> s.heroStyleSkinBuiltin
                "solid" -> s.heroStyleSolid
                "forest" -> s.heroStyleForest
                "pixel" -> s.heroStylePixel
                "custom" -> s.heroStyleCustom
                "none" -> s.heroStyleNone
                else -> s.heroStyleLiquid
            }
        }

    fun save(store: SettingsStore, dark: Boolean) {
        // 自己挑了头图，主题自带的那张就让开
        store.skinHero = skin
        store.heroBackground = background
        store.heroPalette = palette
        store.setHeroColorHex(dark, colorHex)
        store.heroMotion = motion
        store.heroSeed = seed
        store.heroImageData = imageData
        store.heroImageBlur = imageBlur
        store.heroImageBrightness = imageBrightness
        HeroAppearanceRevision.bump()
    }

    companion object {
        val styles = listOf("liquid" to CommonStrings.current.heroStyleLiquid, "pixel" to CommonStrings.current.heroStylePixel, "forest" to CommonStrings.current.heroStyleForest, "solid" to CommonStrings.current.heroStyleSolid, "custom" to CommonStrings.current.heroStyleCustom, "none" to CommonStrings.current.heroStyleNone)
        val motions = listOf("auto" to CommonStrings.current.heroPaletteAuto, "gentle" to CommonStrings.current.heroMotionGentle, "flowing" to CommonStrings.current.heroMotionFlowing, "lively" to CommonStrings.current.heroMotionLively, "still" to CommonStrings.current.heroMotionStill)
        val palettes = listOf(
            "auto" to CommonStrings.current.heroPaletteAuto, "midnight" to CommonStrings.current.heroPaletteMidnight, "orchid" to CommonStrings.current.heroPaletteOrchid,
            "blossom" to CommonStrings.current.heroPaletteBlossom, "lagoon" to CommonStrings.current.heroPaletteLagoon, "honey" to CommonStrings.current.heroPaletteHoney, "custom" to CommonStrings.current.heroPaletteCustom,
        )

        fun read(store: SettingsStore, dark: Boolean) = HeroAppearance(
            palette = store.heroPalette,
            colorHex = store.heroColorHex(dark),
            motion = store.heroMotion,
            seed = store.heroSeed,
            background = store.heroBackground,
            imageData = store.heroImageData,
            imageBlur = store.heroImageBlur,
            imageBrightness = store.heroImageBrightness,
            skin = store.skinHero && AppSkins.current?.look?.hero != null,
        )
    }
}

/**
 * 外观落盘后的进程内信号。首页与设置页各自持有一份 [HeroAppearance]，
 * 改了之后靠它让两边一起重新读，不依赖谁还留在组合里。
 */
object HeroAppearanceRevision {
    var current by singletonState { mutableIntStateOf(0) }
        private set

    fun bump() {
        current++
    }
}

/** 设置页入口用的弹窗：自己读 [SettingsStore]，确定即落盘。 */
@Composable
fun HomeHeroAppearanceDialog(store: SettingsStore, onDismiss: () -> Unit) {
    val dark = LocalIsDarkTheme.current
    val current = remember(HeroAppearanceRevision.current, dark) { HeroAppearance.read(store, dark) }
    HeroAppearanceDialog(
        current = current,
        onDismiss = onDismiss,
        onApply = {
            it.save(store, dark)
            onDismiss()
        },
    )
}

/** 草稿只作用于弹窗预览，确定后落盘；返回、点外面和取消均丢弃草稿。 */@OptIn(ExperimentalEncodingApi::class)
@Composable
fun HeroAppearanceDialog(
    current: HeroAppearance,
    nextStartAt: LocalDateTime? = null,
    examSoon: Boolean = false,
    onDismiss: () -> Unit,
    onApply: (HeroAppearance) -> Unit,
    /** 非 null 时在底部给一行「打开主页设置」（#434）；草稿不落盘，跟取消一样。 */
    onOpenHomeSettings: (() -> Unit)? = null,
) {
    val strings = CommonStrings.current
    val dark = LocalIsDarkTheme.current
    var draft by remember(current, dark) { mutableStateOf(current) }
    var cropSource by remember { mutableStateOf<ImageBitmap?>(null) }
    var imageBusy by remember { mutableStateOf(false) }
    var imageError by remember { mutableStateOf<UiText?>(null) }
    val scope = rememberCoroutineScope()
    val skinHero = AppSkins.current?.look?.hero
    val image = rememberHeadImage(draft, skinHero.takeIf { draft.skin }, nextStartAt, examSoon)
    val pickImage = rememberHeroImagePicker { bytes ->
        scope.launch {
            imageBusy = true
            imageError = null
            val bitmap = withContext(Dispatchers.Default) {
                decodeImageSize(bytes)?.let { decodeImage(bytes, it, maxDim = 1600) }
            }
            imageBusy = false
            if (bitmap != null) {
                cropSource = bitmap
            } else {
                imageError = UiText.dynamic { CommonStrings.of(it).heroImageUnreadable }
            }
        }
    }
    RoundSheet(
        halfFirst = false,
        show = true,
        title = if (cropSource != null) strings.heroCropTitle else strings.heroDialogTitle,
        onDismissRequest = onDismiss,
    ) {
        val source = cropSource
        if (source != null) {
            // 裁的过程中框不能变，否则手上的位置会跳
            val frame = remember(source) { HeroFrames.current }
            val page = DzhzTheme.colors.page
            ImageCropContent(
                image = source,
                busy = imageBusy,
                aspect = frame.aspect,
                guide = { drawHeroGuide(frame, page) },
                hint = if (!frame.card.isEmpty) strings.heroCropHintCard else strings.heroCropHintDefault,
                onCancel = { cropSource = null },
                onCrop = { cropped ->
                    imageBusy = true
                    imageError = null
                    scope.launch {
                        val bytes = withContext(Dispatchers.Default) { encodeHeroImage(cropped) }
                        imageBusy = false
                        if (bytes != null) {
                            draft = draft.copy(
                                background = "custom",
                                imageData = Base64.Default.encode(bytes),
                                imageBlur = SettingsStore.HERO_IMAGE_BLUR_MIN,
                                imageBrightness = SettingsStore.HERO_IMAGE_BRIGHTNESS_MAX,
                            )
                        } else {
                            imageError = UiText.dynamic { CommonStrings.of(it).heroImageSaveFailed }
                        }
                        cropSource = null
                    }
                },
            )
        } else {
            Column {
                // 放在标题下：长按卡片后手指就在上半屏，不用再够到底部
                if (onOpenHomeSettings != null) {
                    Box(Modifier.fillMaxWidth().padding(bottom = 8.dp), contentAlignment = Alignment.Center) {
                        TextLink(strings.heroOpenHomeSettings, onOpenHomeSettings)
                    }
                }
                Column(
                    Modifier.fillMaxWidth().weight(1f, fill = false).verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    HeroPreview(draft, image)
                    val styles = listOfNotNull(
                        ("skin" to strings.heroStyleSkinShort).takeIf { skinHero != null },
                        "liquid" to strings.heroStyleLiquid,
                        "pixel" to strings.heroStylePixel,
                        "forest" to strings.heroStyleForest,
                        "solid" to strings.heroStyleSolid,
                        "custom" to strings.heroStyleCustom,
                        "none" to strings.heroStyleNone,
                    )
                    fun styled(key: String) = if (key == "skin") draft.copy(skin = true) else draft.copy(background = key, skin = false)
                    PictureChoices(styles.map { it.second }, styles.indexOfFirst { it.first == draft.style }, { draft = styled(styles[it].first) }) {
                        val one = styled(styles[it].first)
                        HeadPainting(rememberHeadImage(one, skinHero.takeIf { one.skin }, nextStartAt, examSoon), Modifier.fillMaxSize())
                    }
                    if (draft.style == "custom") {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(strings.heroCustomImage, style = DzhzTheme.type.small)
                            Text(
                                imageError?.resolve().orEmpty(),
                                style = DzhzTheme.type.note,
                                color = DzhzTheme.colors.danger,
                                modifier = Modifier.weight(1f).padding(horizontal = 8.dp),
                            )
                            TextLink(
                                text = if (imageBusy) strings.heroImageProcessing else if (draft.imageData.isEmpty()) strings.heroChooseImage else strings.heroChangeImage,
                                enabled = !imageBusy,
                                onClick = pickImage,
                            )
                        }
                        if (draft.imageData.isNotEmpty()) {
                            HeroSlider(strings.heroBlurLevel, if (draft.imageBlur == 0) strings.heroStyleNone else "${draft.imageBlur} dp", draft.imageBlur, SettingsStore.HERO_IMAGE_BLUR_MIN, SettingsStore.HERO_IMAGE_BLUR_MAX) { draft = draft.copy(imageBlur = it) }
                            HeroSlider(strings.heroBrightness, "${draft.imageBrightness}%", draft.imageBrightness, SettingsStore.HERO_IMAGE_BRIGHTNESS_MIN, SettingsStore.HERO_IMAGE_BRIGHTNESS_MAX) { draft = draft.copy(imageBrightness = it) }
                        }
                    }
                    if (draft.style == "liquid" || draft.style == "solid") {
                        Text(
                            if (dark) strings.heroColorDarkMode else strings.heroColorLightMode,
                            style = DzhzTheme.type.small,
                        )
                    }
                    if (draft.style == "liquid") {
                        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            listOf(
                                "auto" to strings.heroPaletteAuto, "midnight" to strings.heroPaletteMidnight, "orchid" to strings.heroPaletteOrchid,
                                "blossom" to strings.heroPaletteBlossom, "lagoon" to strings.heroPaletteLagoon, "honey" to strings.heroPaletteHoney, "custom" to strings.heroPaletteCustom,
                            ).forEach { (key, label) -> AppFilterChip(selected = draft.palette == key, onClick = { draft = draft.copy(palette = key) }, label = label) }
                        }
                    }
                    // 纯色：默认就是主题色，「跟随主题色」可随时清回去；要别的色就拖取色器或直接填 Hex
                    if (draft.style == "solid") {
                        AppFilterChip(
                            selected = draft.colorHex.isEmpty(),
                            onClick = { draft = draft.copy(colorHex = "") },
                            label = strings.heroFollowThemeColor,
                        )
                        AppColorPicker(
                            color = draft.solidColorOn(DzhzTheme.colors.accent),
                            onColorChanged = { draft = draft.copy(colorHex = CourseColors.toHex(it)) },
                        )
                        HeroHexField(
                            hex = draft.colorHex,
                            fallback = DzhzTheme.colors.accent,
                            onHex = { draft = draft.copy(colorHex = it) },
                        )
                    }
                    if (draft.style == "liquid" && draft.palette == "custom") {
                        AppColorPicker(
                            color = CourseColors.parseHex(draft.colorHex) ?: Color(0xFF2F7CFF),
                            onColorChanged = { draft = draft.copy(colorHex = CourseColors.toHex(it)) },
                        )
                    }
                    if (draft.style == "liquid") {
                        val motions = listOf("still" to strings.heroMotionStill, "gentle" to strings.heroMotionGentle, "flowing" to strings.heroMotionFlowing, "lively" to strings.heroMotionLively)
                        val auto = draft.motion == "auto"
                        HeroSwitch(strings.heroMotionAutoSwitch, auto, { draft = draft.copy(motion = if (it) "auto" else "flowing") })
                        if (!auto) AppSlider(motions.map { it.second }, motions.indexOfFirst { it.first == draft.motion }.coerceAtLeast(0), { draft = draft.copy(motion = motions[it].first) }, title = strings.heroMotionTitle)
                        // 关掉就把此刻的纹理固定下来，「换一种」再抽一次
                        fun another() = (draft.seed.coerceAtLeast(0) + Random.nextInt(1, 10000)) % 10000
                        HeroSwitch(strings.heroSeedDailySwitch, draft.seed < 0, { draft = draft.copy(seed = if (it) -1 else another()) })
                        if (draft.seed >= 0) PillButton(strings.heroSeedShuffle, { draft = draft.copy(seed = another()) }, small = true)
                    }
                }
                Spacer(Modifier.height(16.dp))
                // 「跟随主题色」时 colorHex 是空串，那不是非法输入，不该把确定按钮卡住
                DialogButtons(
                    strings.ok, { onApply(draft) }, cancel = strings.cancel, onCancel = onDismiss,
                    enabled = (draft.style != "custom" || draft.imageData.isNotEmpty()) && (draft.colorHex.isEmpty() || CourseColors.parseHex(draft.colorHex) != null),
                )
            }
        }
    }
}

@Composable
private fun HeroSwitch(title: String, on: Boolean, onChange: (Boolean) -> Unit) = Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
    Text(title, Modifier.weight(1f), style = DzhzTheme.type.small)
    Switch(on, onChange)
}

@Composable
private fun HeroSlider(title: String, figure: String, value: Int, min: Int, max: Int, onChange: (Int) -> Unit) = Column {
    Row(Modifier.fillMaxWidth()) {
        Text(title, Modifier.weight(1f), style = DzhzTheme.type.small)
        Text(figure, style = DzhzTheme.type.small, color = DzhzTheme.colors.muted)
    }
    AppSlider(value.toFloat(), { onChange(it.roundToInt()) }, valueRange = min.toFloat()..max.toFloat())
}

/** 预览：照首页此刻的样子缩小画一遍，比例、底部渐隐、大卡的位置都一致。 */
@Composable
private fun HeroPreview(draft: HeroAppearance, image: HeadImage) {
    val skin = (image as? HeadImage.Skin)?.hero
    val frame = HeroFrames.current
    val dark = LocalIsDarkTheme.current
    val ink = headInk(image)
    val full = LocalDensity.current
    Box(Modifier.fillMaxWidth(), Alignment.Center) {
        // 主题的图案和主体按固定大小画，跟着预览一起缩才是首页上的样子；别的头图不缩
        ScreenPreview(Modifier.heightIn(max = 200.dp), DpSize(frame.width, frame.width / frame.aspect), shrink = skin != null) {
            HeadPainting(
                image,
                Modifier
                    .matchParentSize()
                    .graphicsLayer { compositingStrategy = CompositingStrategy.Offscreen }
                    .drawWithContent {
                        drawContent()
                        drawRect(heroFadeMask(size.height * frame.fadeStart, size.height), blendMode = BlendMode.DstIn)
                    },
            )
            // 缩小后的密度下，首页上的 dp 原样能用：主体站在和首页同一个位置的大卡上
            if (skin != null && !frame.card.isEmpty) Spacer(
                Modifier
                    .offset(frame.width * frame.card.left, frame.width / frame.aspect * frame.card.top)
                    .width(frame.width * frame.card.width)
                    .skinHeroSubject(skin, dark),
            )

            val strings = CommonStrings.current
            CompositionLocalProvider(LocalDensity provides full) {
            Spacer(Modifier.matchParentSize().drawBehind { drawHeroCard(frame, ink) })
            val note = when {
                draft.style == "none" -> strings.heroPreviewNone
                draft.style == "custom" && draft.imageData.isEmpty() -> strings.heroPreviewNoImage
                else -> null
            }
            if (note != null) Text(note, Modifier.align(Alignment.BottomCenter).padding(bottom = 24.dp), color = ink, style = DzhzTheme.type.note)
            }
        }
    }
}

/**
 * 纯色模式的 Hex 输入框：可以直接把 `#RRGGBB` 粘进来。
 *
 * 输入框里保留用户正在打的原文（半截的 `#12` 也算），只在整串能解析成颜色时才回写给草稿；
 * 认不出来就把说明染成错误色，**不**替用户改字。清空这一框 = 回到「跟随主题色」。
 */
@Composable
private fun HeroHexField(
    hex: String,
    /** 没挑过色时框里显示的就是主题色的 Hex（只作提示，落盘的仍是空串）。 */
    fallback: Color,
    onHex: (String) -> Unit,
) {
    val committed = hex.ifEmpty { CourseColors.toHex(fallback) }
    var text by remember { mutableStateOf(committed) }
    // 上一次「由本框写出去」的值：只有外面把它改成别的色（拖取色器、点「跟随主题色」）才整框换新，
    // 否则用户刚打完的大小写、半截输入都会被自己这一下行回写冲掉。
    var emitted by remember { mutableStateOf(hex) }
    SideEffect {
        if (hex != emitted) {
            emitted = hex
            text = committed
        }
    }
    val strings = CommonStrings.current
    val valid = text.isBlank() || CourseColors.parseHex(text) != null
    TextField(
        value = text,
        onValueChange = { typed ->
            text = typed
            val parsed = CourseColors.parseHex(typed)?.let { CourseColors.toHex(it) }
            if (typed.isBlank()) {
                emitted = ""
                onHex("")
            } else if (parsed != null) {
                emitted = parsed
                onHex(parsed)
            }
        },
        label = if (hex.isEmpty()) strings.heroHexLabelFollow else strings.hexColorLabel,
        singleLine = true,
        modifier = Modifier.fillMaxWidth(),
    )
    if (!valid) {
        Text(strings.heroHexInvalid, style = DzhzTheme.type.note, color = DzhzTheme.colors.danger)
    }
}
