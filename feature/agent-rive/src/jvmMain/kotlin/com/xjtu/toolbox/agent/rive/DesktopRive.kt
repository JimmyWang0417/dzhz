package com.xjtu.toolbox.agent.rive

import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asComposeImageBitmap
import androidx.compose.ui.unit.IntSize
import com.xjtu.toolbox.agent.PidaiRigContract
import com.xjtu.toolbox.agent.PidaiRigHost
import com.xjtu.toolbox.agent.bot.cast.Kitten
import com.xjtu.toolbox.agent.bot.cast.Sleepy
import com.xjtu.toolbox.agent.bot.cast.Whale
import com.xjtu.toolbox.agent.rive.l10n.AgentRiveStrings
import io.github.dzhz.ui.platform.decodeImageFull
import dev.muazkadan.rivecmp.RiveDesktop
import dev.muazkadan.rivecmp.native.File
import dev.muazkadan.rivecmp.native.Renderer
import dev.muazkadan.rivecmp.native.ViewModelException
import dev.muazkadan.rivecmp.native.model.Alignment
import dev.muazkadan.rivecmp.native.model.Fit
import dev.muazkadan.rivecmp.native.model.PixelFormat
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.jetbrains.skia.Bitmap
import org.jetbrains.skia.ColorAlphaType
import org.jetbrains.skia.ColorType
import org.jetbrains.skia.ImageInfo
import org.jetbrains.skia.impl.BufferUtil

/** 登记桌面上骨骼角色的画法。运行时和素材等真画到她才加载。 */
fun installPidaiRive() {
    PidaiRigHost.renderers = mapOf(
        Whale.id to desktopRig("pidai_whale"),
        Kitten.id to desktopRig("pidai_cat"),
        Sleepy.id to desktopRig("pidai_sleepy"),
    )
}

private fun desktopRig(name: String): PixelRigRenderer {
    val asset = RigAsset("raw/$name.riv")
    return PixelRigRenderer(
        open = { DesktopRigPlayer(asset.file()) },
        loadStill = { withContext(Dispatchers.IO) { decodeImageFull(readRes("drawable-nodpi/$name.webp")) } },
    )
}

internal fun readRes(path: String): ByteArray =
    checkNotNull(RigAsset::class.java.classLoader.getResourceAsStream(path)) { AgentRiveStrings.current.assetMissingInPackage(path) }.use { it.readBytes() }

/** 一份素材：底栏、屏幕边、输入框上那几只共用，读过一次就留到退出。 */
internal class RigAsset(private val path: String) {
    private val lock = Mutex()
    private var file: File? = null

    suspend fun file(): File = lock.withLock {
        // 读到一半离开页面也读完留着，不然这一份没人收。记下来也在里面做：出了这一层，取消会把结果丢掉
        file ?: withContext(NonCancellable + Dispatchers.IO) {
            // 本机没有对应的原生库（装错架构、被安全软件拦下）时在这里抛
            RiveDesktop.init()
            // 贴图都在素材里，不给加载器，免得它去网上找
            File(readRes(path), fileAssetLoader = null).also { file = it }
        }
    }
}

/** 直接用 Rive-CMP 包好的 C++ 运行时，画进一块 Skia 位图。 */
internal class DesktopRigPlayer(private val file: File) : RigPlayer {
    private val artboard = file.firstArtboard
    private val machine = artboard.stateMachine(artboard.stateMachineNames.first())
    private val viewModel = file.getViewModelByName(VIEW_MODEL)
    private val model = viewModel.createDefaultInstance()
    private val renderer = object : Renderer() {
        override fun draw() = artboard.draw(cppPointer, Fit.CONTAIN, Alignment.CENTER, 1f)
        override fun advance(elapsed: Float) = Unit
    }
    private var bitmap: Bitmap? = null
    private var image: ImageBitmap? = null

    override val sided: Boolean

    init {
        machine.viewModelInstance = model
        sided = checkRig { name, kind ->
            try {
                when (kind) {
                    PidaiRigContract.Kind.NUMBER -> model.getNumberProperty(name)
                    PidaiRigContract.Kind.TRIGGER -> model.getTriggerProperty(name)
                }
                true
            } catch (_: ViewModelException) {
                false
            }
        }
    }

    override fun number(name: String, value: Float) {
        model.getNumberProperty(name).value = value
    }

    override fun fire(name: String) = model.getTriggerProperty(name).trigger()

    override fun advance(seconds: Float): Boolean = machine.advance(seconds)

    override fun draw(size: IntSize): ImageBitmap {
        val target = bitmap?.takeIf { it.width == size.width && it.height == size.height } ?: allocate(size)
        // 运行时只往上画，不清上一帧
        target.erase(0)
        renderer.draw()
        target.notifyPixelsChanged()
        return checkNotNull(image)
    }

    private fun allocate(size: IntSize): Bitmap {
        val next = Bitmap()
        // 两边各带一份 Skia，默认的字节顺序不一定相同，写死
        next.allocPixels(ImageInfo(size.width, size.height, ColorType.RGBA_8888, ColorAlphaType.PREMUL))
        val pixels = checkNotNull(next.peekPixels()) { AgentRiveStrings.current.bitmapMissingPixels }
        renderer.setBuffer(
            BufferUtil.getByteBufferFromPointer(pixels.addr, next.rowBytes * next.height),
            next.width, next.height, next.rowBytes, PixelFormat.RGBA_8888,
        )
        bitmap?.close()
        bitmap = next
        image = next.asComposeImageBitmap()
        return next
    }

    override fun close() {
        renderer.release()
        // 素材留着给别的几只用，自己这一份从它名下摘掉再放
        viewModel.dependencies.remove(model)
        file.dependencies.remove(artboard)
        file.dependencies.remove(viewModel)
        artboard.release()
        model.release()
        viewModel.release()
        bitmap?.close()
        bitmap = null
        image = null
    }
}
