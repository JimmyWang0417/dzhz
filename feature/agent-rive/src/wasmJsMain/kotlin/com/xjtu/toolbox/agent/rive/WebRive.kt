@file:OptIn(kotlin.js.ExperimentalWasmJsInterop::class)

package com.xjtu.toolbox.agent.rive

import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asComposeImageBitmap
import androidx.compose.ui.unit.IntSize
import com.xjtu.toolbox.agent.PidaiRigContract
import com.xjtu.toolbox.agent.PidaiRigHost
import com.xjtu.toolbox.agent.bot.cast.Kitten
import com.xjtu.toolbox.agent.bot.cast.Sleepy
import com.xjtu.toolbox.agent.bot.cast.Whale
import io.github.dzhz.ui.platform.decodeImageFull
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.await
import org.jetbrains.skia.Bitmap
import org.jetbrains.skia.ColorAlphaType
import org.jetbrains.skia.ColorType
import org.jetbrains.skia.ImageInfo
import org.khronos.webgl.Int8Array
import org.khronos.webgl.toByteArray
import kotlin.js.Promise

/** 登记网页上骨骼角色的画法。运行时（约 1 MB）和素材等真画到她才下载，都从本站取。 */
fun installPidaiRive() {
    PidaiRigHost.renderers = mapOf(
        Whale.id to webRig("pidai_whale"),
        Kitten.id to webRig("pidai_cat"),
        Sleepy.id to webRig("pidai_sleepy"),
    )
}

private fun webRig(name: String) = PixelRigRenderer(
    open = {
        val opening = openRig("pidai/$name.riv")
        val rig = try {
            opening.await<JsRig>()
        } catch (e: CancellationException) {
            // 等下载时离开了页面：那边照样会开出一只来，开好就关掉
            closeWhenOpened(opening)
            throw e
        }
        try {
            WebRigPlayer(rig)
        } catch (e: Throwable) {
            rig.close()
            throw e
        }
    },
    loadStill = { decodeImageFull(fetchBytes("pidai/$name.webp").await<Int8Array>().toByteArray()) },
)

private class WebRigPlayer(private val rig: JsRig) : RigPlayer {
    private val bitmap = Bitmap()

    override val sided = checkRig { name, kind ->
        when (kind) {
            PidaiRigContract.Kind.NUMBER -> rig.hasNumber(name)
            PidaiRigContract.Kind.TRIGGER -> rig.hasTrigger(name)
        }
    }

    override fun number(name: String, value: Float) = rig.number(name, value)
    override fun fire(name: String) = rig.fire(name)
    override fun advance(seconds: Float): Boolean = rig.advance(seconds)

    override fun draw(size: IntSize): ImageBitmap {
        val pixels = rig.draw(size.width, size.height).toByteArray()
        // 画布读出来的像素没有预乘透明度
        bitmap.installPixels(ImageInfo(size.width, size.height, ColorType.RGBA_8888, ColorAlphaType.UNPREMUL), pixels, size.width * 4)
        bitmap.notifyPixelsChanged()
        return bitmap.asComposeImageBitmap()
    }

    override fun close() {
        rig.close()
        bitmap.close()
    }
}

private external interface JsRig : JsAny {
    fun hasNumber(name: String): Boolean
    fun hasTrigger(name: String): Boolean
    fun number(name: String, value: Float)
    fun fire(name: String)
    fun advance(seconds: Float): Boolean
    fun draw(width: Int, height: Int): Int8Array
    fun close()
}

@JsFun(
    """(url) => fetch(url).then((response) => {
  if (!response.ok) throw new Error(url + ' HTTP ' + response.status);
  return response.arrayBuffer();
}).then((buffer) => new Int8Array(buffer))""",
)
private external fun fetchBytes(url: String): Promise<Int8Array>

/**
 * 用官方运行时打开一只角色，画在一块不上屏的画布上，再把像素读回来。
 * 运行时和素材各只取一次、大家共用；取失败的不留着，下次再试。
 */
@JsFun(
    """async (url) => { // l10n-ignore
  const shared = (globalThis.__dzhzRive ??= { files: {} });
  const once = (box, key, make) => (box[key] ??= make().catch((e) => { delete box[key]; throw e; }));
  const rive = await once(shared, 'runtime', async () => {
    const module = await import('@rive-app/canvas-advanced');
    return module.default({ locateFile: () => new URL('@rive-app/canvas-advanced/rive.wasm', import.meta.url).href });
  });
  const file = await once(shared.files, url, async () => {
    const response = await fetch(url);
    if (!response.ok) throw new Error(url + ' HTTP ' + response.status);
    return rive.load(new Uint8Array(await response.arrayBuffer()));
  });
  const source = file.viewModelByName('Pidai');
  const model = source && (source.defaultInstance() ?? source.instance());
  if (!model) throw new Error(url + ' 没有名为 Pidai 的 ViewModel');
  const artboard = file.defaultArtboard();
  const machine = new rive.StateMachineInstance(artboard.stateMachineByIndex(0), artboard);
  artboard.bindViewModelInstance(model);
  machine.bindViewModelInstance(model);
  const canvas = document.createElement('canvas');
  const context = canvas.getContext('2d', { willReadFrequently: true });
  const renderer = rive.makeRenderer(canvas);
  const found = Object.fromEntries(model.getProperties().map((p) => [p.name, p.type]));
  return {
    hasNumber: (name) => found[name] === 'number',
    hasTrigger: (name) => found[name] === 'trigger',
    number: (name, value) => { model.number(name).value = value; },
    fire: (name) => { model.trigger(name).trigger(); },
    advance: (seconds) => machine.advanceAndApply(seconds),
    draw: (width, height) => {
      if (canvas.width !== width || canvas.height !== height) { canvas.width = width; canvas.height = height; }
      renderer.clear();
      renderer.save();
      renderer.align(rive.Fit.contain, rive.Alignment.center, { minX: 0, minY: 0, maxX: width, maxY: height }, artboard.bounds);
      artboard.draw(renderer);
      renderer.restore();
      renderer.flush?.();
      rive.resolveAnimationFrame();
      return new Int8Array(context.getImageData(0, 0, width, height).data.buffer);
    },
    close: () => { renderer.delete?.(); machine.delete(); artboard.delete(); model.unref?.(); },
  };
}""",
)
private external fun openRig(url: String): Promise<JsRig>

@JsFun("(opening) => { opening.then((rig) => rig.close(), () => {}); }")
private external fun closeWhenOpened(opening: Promise<JsRig>)
