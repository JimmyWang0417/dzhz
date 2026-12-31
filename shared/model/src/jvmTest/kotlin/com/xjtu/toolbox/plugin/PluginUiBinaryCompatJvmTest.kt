package com.xjtu.toolbox.plugin

import com.xjtu.toolbox.plugin.api.UiAlign
import com.xjtu.toolbox.plugin.api.UiBadgeNode
import com.xjtu.toolbox.plugin.api.UiBadgeTone
import com.xjtu.toolbox.plugin.api.UiButtonNode
import com.xjtu.toolbox.plugin.api.UiButtonStyle
import com.xjtu.toolbox.plugin.api.UiCardNode
import com.xjtu.toolbox.plugin.api.UiCollapsibleNode
import com.xjtu.toolbox.plugin.api.UiColumnNode
import com.xjtu.toolbox.plugin.api.UiConfirmActionNode
import com.xjtu.toolbox.plugin.api.UiCountdownNode
import com.xjtu.toolbox.plugin.api.UiDebouncedFieldNode
import com.xjtu.toolbox.plugin.api.UiDividerNode
import com.xjtu.toolbox.plugin.api.UiEmptyNode
import com.xjtu.toolbox.plugin.api.UiFieldNode
import com.xjtu.toolbox.plugin.api.UiFillWidthNode
import com.xjtu.toolbox.plugin.api.UiFlowRowNode
import com.xjtu.toolbox.plugin.api.UiGridNode
import com.xjtu.toolbox.plugin.api.UiIconButtonNode
import com.xjtu.toolbox.plugin.api.UiIconNode
import com.xjtu.toolbox.plugin.api.UiImageNode
import com.xjtu.toolbox.plugin.api.UiKeyValueNode
import com.xjtu.toolbox.plugin.api.UiKeyedNode
import com.xjtu.toolbox.plugin.api.UiListItemNode
import com.xjtu.toolbox.plugin.api.UiLoadingNode
import com.xjtu.toolbox.plugin.api.UiNode
import com.xjtu.toolbox.plugin.api.UiProgressNode
import com.xjtu.toolbox.plugin.api.UiRichTextNode
import com.xjtu.toolbox.plugin.api.UiRowNode
import com.xjtu.toolbox.plugin.api.UiScrollRowNode
import com.xjtu.toolbox.plugin.api.UiSelectNode
import com.xjtu.toolbox.plugin.api.UiSliderNode
import com.xjtu.toolbox.plugin.api.UiSpacerNode
import com.xjtu.toolbox.plugin.api.UiSwitchNode
import com.xjtu.toolbox.plugin.api.UiTextColor
import com.xjtu.toolbox.plugin.api.UiTextNode
import com.xjtu.toolbox.plugin.api.UiTextStyle
import com.xjtu.toolbox.plugin.api.UiWeightNode
import java.lang.reflect.Modifier
import kotlin.jvm.internal.DefaultConstructorMarker
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** 守护插件 API v2 的 25 个既有节点 JVM ABI 完全不变，以及 v3 新增的 6 个节点构造签名正确。 */
class PluginUiBinaryCompatJvmTest {

    private val intT: Class<*> = Int::class.javaPrimitiveType!!
    private val longT: Class<*> = Long::class.javaPrimitiveType!!
    private val floatT: Class<*> = Float::class.javaPrimitiveType!!
    private val boolT: Class<*> = Boolean::class.javaPrimitiveType!!
    private val listT: Class<*> = List::class.java
    private val stringT: Class<*> = String::class.java
    private val nodeT: Class<*> = UiNode::class.java
    private val markerT: Class<*> = DefaultConstructorMarker::class.java

    @Test
    fun `v2 existing 25 UiNode classes preserve superclass and constructors`() {
        assertNodeOverloads(
            UiColumnNode::class.java,
            arrayOf(listT, intT, UiAlign::class.java),
            minArity = 1,
            hasDefaultMarker = true,
        )
        assertNodeOverloads(
            UiRowNode::class.java,
            arrayOf(listT, intT, UiAlign::class.java, UiAlign::class.java),
            minArity = 1,
            hasDefaultMarker = true,
        )
        assertNodeCtor(UiFillWidthNode::class.java, arrayOf(nodeT), hasDefaultMarker = false)
        assertNodeOverloads(
            UiTextNode::class.java,
            arrayOf(
                stringT,
                UiTextStyle::class.java,
                boolT,
                intT,
                UiTextColor::class.java,
                Integer::class.java,
                boolT,
                boolT,
                boolT,
                boolT,
                stringT,
            ),
            minArity = 1,
            hasDefaultMarker = true,
        )
        assertNodeCtor(UiRichTextNode::class.java, arrayOf(listT, UiTextStyle::class.java), hasDefaultMarker = true)
        assertNodeOverloads(
            UiCardNode::class.java,
            arrayOf(nodeT, stringT, intT),
            minArity = 1,
            hasDefaultMarker = true,
        )
        assertNodeOverloads(
            UiButtonNode::class.java,
            arrayOf(stringT, stringT, UiButtonStyle::class.java, boolT, boolT),
            minArity = 2,
            hasDefaultMarker = true,
        )
        assertNodeCtor(
            UiSwitchNode::class.java,
            arrayOf(stringT, boolT, stringT, stringT, boolT),
            hasDefaultMarker = true,
        )
        assertNodeCtor(UiKeyValueNode::class.java, arrayOf(stringT, stringT, boolT), hasDefaultMarker = true)
        assertNodeCtor(UiProgressNode::class.java, arrayOf(floatT, stringT), hasDefaultMarker = true)
        assertNodeCtor(UiGridNode::class.java, arrayOf(intT, listT), hasDefaultMarker = false)
        assertNodeCtor(UiWeightNode::class.java, arrayOf(floatT, nodeT), hasDefaultMarker = false)
        assertNodeCtor(UiScrollRowNode::class.java, arrayOf(listT, intT), hasDefaultMarker = true)
        assertNodeCtor(UiFlowRowNode::class.java, arrayOf(listT, intT), hasDefaultMarker = true)
        assertNodeCtor(UiBadgeNode::class.java, arrayOf(stringT, UiBadgeTone::class.java), hasDefaultMarker = true)
        assertNodeCtor(
            UiListItemNode::class.java,
            arrayOf(stringT, stringT, stringT, stringT),
            hasDefaultMarker = true,
        )
        assertNodeCtor(
            UiFieldNode::class.java,
            arrayOf(stringT, stringT, stringT, stringT),
            hasDefaultMarker = true,
        )
        assertNodeCtor(UiImageNode::class.java, arrayOf(stringT, intT), hasDefaultMarker = true)
        assertNodeCtor(UiIconNode::class.java, arrayOf(stringT, intT), hasDefaultMarker = true)
        assertNodeOverloads(
            UiIconButtonNode::class.java,
            arrayOf(stringT, stringT, boolT, intT, stringT),
            minArity = 2,
            hasDefaultMarker = true,
        )
        assertNodeCtor(
            UiSelectNode::class.java,
            arrayOf(stringT, stringT, listT, stringT, stringT),
            hasDefaultMarker = true,
        )
        assertNodeCtor(UiDividerNode::class.java, emptyArray(), hasDefaultMarker = false)
        assertNodeCtor(UiSpacerNode::class.java, arrayOf(intT), hasDefaultMarker = true)
        assertNodeCtor(UiLoadingNode::class.java, arrayOf(stringT), hasDefaultMarker = true)
        assertNodeCtor(UiEmptyNode::class.java, arrayOf(stringT, stringT), hasDefaultMarker = true)
    }

    @Test
    fun `v3 new 6 UiNode classes extend UiNode and expose expected constructors`() {
        assertNodeOverloads(
            UiCountdownNode::class.java,
            arrayOf(longT, longT, java.lang.Long::class.java, stringT, boolT, boolT, stringT),
            minArity = 2,
            hasDefaultMarker = true,
        )
        assertNodeOverloads(
            UiDebouncedFieldNode::class.java,
            arrayOf(stringT, stringT, stringT, stringT, intT, stringT, boolT, boolT),
            minArity = 3,
            hasDefaultMarker = true,
        )
        assertNodeOverloads(
            UiCollapsibleNode::class.java,
            arrayOf(stringT, nodeT, stringT, boolT),
            minArity = 2,
            hasDefaultMarker = true,
        )
        assertNodeOverloads(
            UiConfirmActionNode::class.java,
            arrayOf(nodeT, stringT, stringT, stringT, stringT, boolT),
            minArity = 4,
            hasDefaultMarker = true,
        )
        assertNodeCtor(UiKeyedNode::class.java, arrayOf(stringT, nodeT), hasDefaultMarker = false)
        assertNodeOverloads(
            UiSliderNode::class.java,
            arrayOf(stringT, floatT, floatT, floatT, floatT, stringT, stringT, boolT),
            minArity = 2,
            hasDefaultMarker = true,
        )
    }

    private fun assertNodeCtor(
        clazz: Class<*>,
        params: Array<Class<*>>,
        hasDefaultMarker: Boolean,
    ) {
        assertEquals(UiNode::class.java, clazz.superclass, "${clazz.simpleName} must directly extend UiNode")
        val ctor = clazz.getDeclaredConstructor(*params)
        assertTrue(Modifier.isPublic(ctor.modifiers), "${clazz.simpleName} primary ctor must be public")
        if (hasDefaultMarker) {
            clazz.getDeclaredConstructor(*params, intT, markerT)
        }
    }

    private fun assertNodeOverloads(
        clazz: Class<*>,
        fullParams: Array<Class<*>>,
        minArity: Int,
        hasDefaultMarker: Boolean,
    ) {
        assertEquals(UiNode::class.java, clazz.superclass, "${clazz.simpleName} must directly extend UiNode")
        for (arity in minArity..fullParams.size) {
            val slice = fullParams.copyOfRange(0, arity)
            val ctor = clazz.getDeclaredConstructor(*slice)
            assertTrue(
                Modifier.isPublic(ctor.modifiers),
                "${clazz.simpleName} overload arity=$arity must be public",
            )
        }
        if (hasDefaultMarker) {
            clazz.getDeclaredConstructor(*fullParams, intT, markerT)
        }
    }
}
