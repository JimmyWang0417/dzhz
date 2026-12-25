package com.xjtu.toolbox.ui

import com.xjtu.toolbox.ui.glass.coui.couiFloatingContourShader
import com.xjtu.toolbox.ui.glass.coui.couiFloatingShader
import com.xjtu.toolbox.ui.glass.coui.couiFloatingStandaloneShader
import java.io.File
import java.lang.reflect.Modifier
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import org.jetbrains.skia.RuntimeEffect

/** 公共层里写成常量的着色器全部编一遍：有的只在某个机型、某个开关下才用到，平时的界面测试走不到。 */
class ShaderCompileTest {
    @Test fun everyShaderConstantCompiles() {
        val classes = File(Class.forName("com.xjtu.toolbox.ui.glass.coui.CouiEdgeKt").protectionDomain.codeSource.location.toURI())
        assertTrue(classes.isDirectory, "要从编译输出目录里找：$classes")
        val shaders = classes.walkTopDown().filter { it.extension == "class" && "\$" !in it.name }
            .map { it.relativeTo(classes).path.removeSuffix(".class").replace(File.separatorChar, '.') }
            .mapNotNull { runCatching { Class.forName(it, false, javaClass.classLoader) }.getOrNull() }
            .flatMap { type ->
                type.declaredFields.asSequence().filter { Modifier.isStatic(it.modifiers) && it.type == String::class.java }
                    .mapNotNull { field -> runCatching { field.isAccessible = true; field.get(null) as String }.getOrNull()?.let { "${type.simpleName}.${field.name}" to it } }
            }
            .filter { (_, source) -> Regex("""half4\s+main\s*\(|vec4\s+main\s*\(|float4\s+main\s*\(""").containsMatchIn(source) }
            // 浮层的几段主函数要和公用函数拼起来才完整，下面测拼好的
            .filterNot { (name, _) -> name.startsWith("CouiFloatingShaderKt.") }
            .toList() + floating()
        assertTrue(shaders.size > 5, "没找到着色器常量：${shaders.map { it.first }}")
        val broken = shaders.mapNotNull { (name, source) ->
            runCatching { RuntimeEffect.makeForShader(source).close() }.exceptionOrNull()?.let { "$name: ${it.message?.take(300)}" }
        }
        assertEquals(emptyList(), broken)
    }

    private fun floating() = (1..3).map { "couiFloatingShader($it)" to couiFloatingShader(it) } +
        ("couiFloatingStandaloneShader" to couiFloatingStandaloneShader()) +
        ("couiFloatingContourShader" to couiFloatingContourShader())
}
