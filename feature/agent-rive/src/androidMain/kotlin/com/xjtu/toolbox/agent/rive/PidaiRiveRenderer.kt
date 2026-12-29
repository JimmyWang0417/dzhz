package com.xjtu.toolbox.agent.rive

import android.content.Context
import android.util.Log
import androidx.annotation.DrawableRes
import androidx.compose.foundation.Image
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.RememberObserver
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import app.rive.Result
import app.rive.Rive
import app.rive.RiveFileSource
import app.rive.RiveFrameRate
import app.rive.RivePointerInputMode
import app.rive.ViewModelInstance
import app.rive.ViewModelSource
import app.rive.core.RiveWorker
import app.rive.rememberArtboardResult
import app.rive.rememberRiveFile
import app.rive.rememberStateMachineResult
import app.rive.rememberViewModelInstanceResult
import app.rive.runtime.kotlin.core.ViewModel.PropertyDataType
import com.xjtu.toolbox.agent.PidaiRigContract
import com.xjtu.toolbox.agent.PidaiRigDriver
import com.xjtu.toolbox.agent.PidaiRigInputs
import com.xjtu.toolbox.agent.PidaiRigRenderer
import com.xjtu.toolbox.agent.PidaiRigSink
import com.xjtu.toolbox.agent.rive.l10n.AgentRiveStrings
import io.github.dzhz.ui.page.LocalPageSettling
import io.github.dzhz.ui.page.LocalPageVisible
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay

private const val TAG = "PidaiRive"
private const val VIEW_MODEL = "Pidai"

/** 用 rive-android 的 Compose API 画小岱（#1121）。属性契约见 [PidaiRigContract]，[still] 是待命姿势的静态图。 */
class PidaiRiveRenderer(private val source: RiveFileSource, @param:DrawableRes private val still: Int) : PidaiRigRenderer {

    @Composable
    override fun Still(modifier: Modifier) = Image(painterResource(still), contentDescription = null, modifier = modifier)

    @Composable
    override fun Render(inputs: PidaiRigInputs, modifier: Modifier, onReady: () -> Unit, onFailed: () -> Unit) {
        val context = LocalContext.current
        val fail by rememberUpdatedState(onFailed)
        val worker = remember { WorkerLease(context) }.worker
        if (worker == null) {
            LaunchedEffect(Unit) { fail() }
            return
        }
        val fileResult = rememberRiveFile(source, worker)
        when (fileResult) {
            is Result.Loading -> return
            is Result.Error -> {
                LaunchedEffect(fileResult) {
                    Log.w(TAG, AgentRiveStrings.current.assetLoadFailed, fileResult.throwable)
                    fail()
                }
                return
            }
            is Result.Success -> Unit
        }
        val file = fileResult.value
        // 先核对属性再画：运行时对不存在的属性只打日志，不会报错
        var checked by remember(file) { mutableStateOf(false) }
        var sided by remember(file) { mutableStateOf(false) }
        LaunchedEffect(file) {
            val missing = try {
                val found = file.getViewModelProperties(VIEW_MODEL).associate { it.name to it.type.toKind() }
                sided = found[PidaiRigContract.SIDE] == PidaiRigContract.Kind.NUMBER
                PidaiRigContract.missing(found)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.w(TAG, AgentRiveStrings.current.assetReadPropertiesFailed, e)
                PidaiRigContract.properties.keys
            }
            if (missing.isEmpty()) {
                checked = true
            } else {
                Log.w(TAG, AgentRiveStrings.current.rigMissingProperties(missing))
                fail()
            }
        }
        if (!checked) return
        val instance = when (val result = rememberViewModelInstanceResult(file, INSTANCE)) {
            is Result.Loading -> return
            is Result.Error -> {
                LaunchedEffect(result) { fail() }
                return
            }
            is Result.Success -> result.value
        }

        // 自己取画板和状态机：交给 Rive() 去取，缺了它只是什么都不画，不会报失败
        val artboard = when (val result = rememberArtboardResult(file)) {
            is Result.Loading -> return
            is Result.Error -> {
                LaunchedEffect(result) { fail() }
                return
            }
            is Result.Success -> result.value
        }
        val stateMachine = when (val result = rememberStateMachineResult(artboard)) {
            is Result.Loading -> return
            is Result.Error -> {
                LaunchedEffect(result) {
                    Log.w(TAG, AgentRiveStrings.current.assetMissingStateMachine, result.throwable)
                    fail()
                }
                return
            }
            is Result.Success -> result.value
        }

        // 页面盖住或正在转场时停下（与内置角色同一条规则）
        val visible = LocalPageVisible.current.value && !LocalPageSettling.current.value
        val driver = remember(instance) { PidaiRigDriver(instance.asSink(), sided) }
        // 首帧回调是 post 出来的，可能在离开界面、instance 已关闭之后才到
        var disposed by remember(instance) { mutableStateOf(false) }
        DisposableEffect(instance) { onDispose { disposed = true } }
        LaunchedEffect(driver, visible) {
            if (!visible) return@LaunchedEffect
            var last = System.nanoTime()
            while (true) {
                val now = System.nanoTime()
                val active = driver.step((now - last) / 1e9f, inputs)
                last = now
                // 没有变化时放慢轮询，不排界面帧
                if (active) withFrameNanos { } else delay(33)
            }
        }
        Rive(
            file = file,
            modifier = modifier,
            playing = visible,
            artboard = artboard,
            stateMachine = stateMachine,
            viewModelInstance = instance,
            pointerInputMode = RivePointerInputMode.PassThrough,
            frameRate = FRAME_RATE,
            onBitmapAvailable = {
                onReady()
                // 静止的角色只画一帧就停；模拟器上这一帧偶尔没正确上屏，会一直是花屏或空白，补画一帧
                if (!disposed) driver.repaint()
            },
        )
    }

    private companion object {
        val FRAME_RATE = RiveFrameRate.Capped(60f)

        /** 指明用核对过属性的那个 ViewModel，不用画板默认的，两者可能不是同一个。 */
        val INSTANCE = ViewModelSource.Named(VIEW_MODEL).defaultInstance()
    }
}

private fun PropertyDataType.toKind(): PidaiRigContract.Kind? = when (this) {
    PropertyDataType.NUMBER -> PidaiRigContract.Kind.NUMBER
    PropertyDataType.TRIGGER -> PidaiRigContract.Kind.TRIGGER
    else -> null
}

private fun ViewModelInstance.asSink() = object : PidaiRigSink {
    override fun number(name: String, value: Float) = setNumber(name, value)
    override fun fire(name: String) = fireTrigger(name)
}

/** 占用一份 [SharedWorker]。用 [RememberObserver] 是因为组合可能中途作废，那时 DisposableEffect 不会执行。 */
private class WorkerLease(context: Context) : RememberObserver {
    val worker: RiveWorker? = SharedWorker.acquire(context)
    private var released = worker == null

    override fun onRemembered() = Unit
    override fun onForgotten() = release()
    override fun onAbandoned() = release()

    private fun release() {
        if (released) return
        released = true
        SharedWorker.release()
    }
}

/**
 * 全 App 共用一条 Rive 工作线程和一个 GL 上下文，没人用时释放。只在主线程调用。
 * 不用 `rememberRiveWorker`：它每处各建一个，还会随界面启动音频引擎，角色没有声音。
 */
private object SharedWorker {
    private var worker: RiveWorker? = null
    private var users = 0

    fun acquire(context: Context): RiveWorker? {
        val current = worker ?: try {
            app.rive.runtime.kotlin.core.Rive.init(context.applicationContext)
            RiveWorker().also { worker = it }
        } catch (e: Throwable) {
            // 缺 so 是 UnsatisfiedLinkError，不是 Exception
            Log.w(TAG, AgentRiveStrings.current.riveInitFailed, e)
            return null
        }
        users++
        return current
    }

    fun release() {
        if (--users > 0) return
        worker?.release(TAG, AgentRiveStrings.current.riveWorkerIdleRelease)
        worker = null
    }
}
