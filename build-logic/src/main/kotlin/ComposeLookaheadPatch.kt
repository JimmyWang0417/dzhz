import com.android.build.api.instrumentation.AsmClassVisitorFactory
import com.android.build.api.instrumentation.ClassContext
import com.android.build.api.instrumentation.ClassData
import com.android.build.api.instrumentation.FramesComputationMode
import com.android.build.api.instrumentation.InstrumentationParameters
import com.android.build.api.instrumentation.InstrumentationScope
import com.android.build.api.variant.ApplicationAndroidComponentsExtension
import org.gradle.api.Plugin
import org.gradle.api.Project
import org.objectweb.asm.ClassVisitor
import org.objectweb.asm.Label
import org.objectweb.asm.MethodVisitor
import org.objectweb.asm.Opcodes

/**
 * 给 Compose UI 打的构建期补丁（#1038）。
 *
 * LookaheadScope（一镜到底的 SharedTransitionLayout 就是一个）里，父节点在 lookahead 里摆放子项前会把
 * 「待重新测量」的子项先测一遍（`LookaheadPassDelegate.onBeforeLayoutChildren`），但没有跳过已回收进
 * 复用池的列表项；`remeasure` 遇到已回收节点直接抛「measure is called on a deactivated node」。
 * 普通那一遍（`MeasurePassDelegate`）对已回收节点不做这条检查。
 *
 * 补丁在 `LookaheadPassDelegate.remeasure` 开头加一句：节点已回收就返回 false（尺寸未变），不测量。
 * 「待重新测量」的标记保留，节点被复用时照常重测。
 *
 * 只认 Compose UI 1.13.x 的字节码：找不到目标方法就让构建失败，升级 Compose 时据此复查，
 * 上游修好后删掉本插件与 app 里的 `id("toolbox.compose.lookahead-patch")`。
 */
class ComposeLookaheadPatchPlugin : Plugin<Project> {
    override fun apply(target: Project) {
        target.plugins.withId("com.android.application") {
            target.extensions.getByType(ApplicationAndroidComponentsExtension::class.java).onVariants { variant ->
                // components 含 variant 本身与单元测试等嵌套组件，测试里跑的也是打过补丁的 Compose
                variant.components.forEach { component ->
                    component.instrumentation.transformClassesWith(
                        ComposeLookaheadPatch::class.java,
                        InstrumentationScope.ALL,
                    ) {}
                    component.instrumentation.setAsmFramesComputationMode(
                        FramesComputationMode.COMPUTE_FRAMES_FOR_INSTRUMENTED_METHODS,
                    )
                }
            }
        }
    }
}

abstract class ComposeLookaheadPatch : AsmClassVisitorFactory<InstrumentationParameters.None> {
    override fun isInstrumentable(classData: ClassData): Boolean = classData.className == TARGET

    override fun createClassVisitor(classContext: ClassContext, nextClassVisitor: ClassVisitor): ClassVisitor =
        PatchVisitor(nextClassVisitor)

    private class PatchVisitor(next: ClassVisitor) : ClassVisitor(Opcodes.ASM9, next) {
        private var patched = 0
        private var hasGetter = false

        override fun visitMethod(
            access: Int,
            name: String,
            descriptor: String,
            signature: String?,
            exceptions: Array<out String>?,
        ): MethodVisitor {
            val mv = super.visitMethod(access, name, descriptor, signature, exceptions)
            if (name == "getLayoutNode" && descriptor == "()L$NODE;") hasGetter = true
            // remeasure(constraints: Constraints): Boolean，Constraints 是 inline class，方法名带哈希后缀
            if (!name.startsWith("remeasure-") || descriptor != "(J)Z") return mv
            patched++
            return object : MethodVisitor(Opcodes.ASM9, mv) {
                override fun visitCode() {
                    super.visitCode()
                    val proceed = Label()
                    visitVarInsn(Opcodes.ALOAD, 0)
                    visitMethodInsn(Opcodes.INVOKESPECIAL, OWNER, "getLayoutNode", "()L$NODE;", false)
                    visitMethodInsn(Opcodes.INVOKEVIRTUAL, NODE, "isDeactivated", "()Z", false)
                    visitJumpInsn(Opcodes.IFEQ, proceed)
                    visitInsn(Opcodes.ICONST_0)
                    visitInsn(Opcodes.IRETURN)
                    visitLabel(proceed)
                }
            }
        }

        override fun visitEnd() {
            check(patched == 1 && hasGetter) {
                "ComposeLookaheadPatch（#1038）：$TARGET 的 remeasure 或 getLayoutNode 与 Compose UI 1.13 不一致" +
                    "（命中 $patched 个 remeasure，getLayoutNode=${hasGetter}）。升级 Compose 后请确认上游是否已修复，" +
                    "已修复就删掉这个补丁，否则按新字节码调整。"
            }
            super.visitEnd()
        }
    }

    private companion object {
        const val TARGET = "androidx.compose.ui.node.LookaheadPassDelegate"
        const val OWNER = "androidx/compose/ui/node/LookaheadPassDelegate"
        const val NODE = "androidx/compose/ui/node/LayoutNode"
    }
}
