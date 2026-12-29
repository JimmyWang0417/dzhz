package com.xjtu.toolbox.notify

import com.sun.jna.Function
import com.sun.jna.Library
import com.sun.jna.Native
import com.sun.jna.Pointer
import com.sun.jna.WString
import com.sun.jna.platform.win32.Guid
import com.sun.jna.ptr.PointerByReference
import com.xjtu.toolbox.platform.Log
import java.io.File

/**
 * Windows 系统 Toast：用 JNA 直接调 WinRT（`Windows.UI.Notifications`），不起 PowerShell、不装额外依赖。
 *
 * Toast 必须挂在一个带 AppUserModelID 的「开始菜单快捷方式」上才会显示。安装器负责建这个快捷方式
 * （[AUMID]，名字 [SHORTCUT_NAME]）；找不到就当这条通道不可用，调用方降级到托盘气泡，而不是静默丢掉。
 * 每个 COM 调用都检查 HRESULT，取到的接口无论成败都 Release。点击用协议激活（`xjtu://…`，见 [ToastXml]）。
 */
class WindowsToastNotifier(
    private val shortcutDirs: List<File> = defaultShortcutDirs(),
) : DesktopNotifier {

    private val shortcutPresent: Boolean by lazy { shortcutDirs.any { File(it, SHORTCUT_NAME).isFile } }

    @Volatile
    private var broken = false

    private val aumidSet: Boolean by lazy { setProcessAumid() }

    override val available: Boolean
        get() = !broken && System.getProperty("os.name").orEmpty().startsWith("Windows") && shortcutPresent && aumidSet

    override fun notify(notice: DesktopNotice): Boolean {
        if (!available) return false
        return try {
            show(ToastXml.build(notice))
        } catch (e: Throwable) {
            // 缺 combase 入口、JNA 加载失败等环境问题：这条通道以后都不试了
            broken = true
            Log.w(TAG, "Toast 通道不可用：${e.javaClass.simpleName} ${e.message}") // l10n-ignore // l10n-ignore
            false
        }
    }

    private fun show(xml: String): Boolean {
        val hrInit = Combase.INSTANCE.RoInitialize(RO_INIT_MULTITHREADED)
        // S_OK / S_FALSE：本线程已初始化过也算成功；RPC_E_CHANGED_MODE：线程已按别的模式初始化，照用
        if (hrInit < 0 && hrInit != RPC_E_CHANGED_MODE) return fail("RoInitialize", hrInit)
        val owned = ArrayList<Pointer>()
        try {
            val inspectable = activate("Windows.Data.Xml.Dom.XmlDocument", owned) ?: return false
            val io = queryInterface(inspectable, IID_XML_DOCUMENT_IO, owned) ?: return false
            val loaded = withHString(xml) { call(io, VT_LOAD_XML, it) }
            if (loaded < 0) return fail("LoadXml", loaded)
            val doc = queryInterface(inspectable, IID_XML_DOCUMENT, owned) ?: return false

            val factory = factory("Windows.UI.Notifications.ToastNotification", IID_TOAST_FACTORY, owned) ?: return false
            val toast = outPointer("CreateToastNotification", owned) { call(factory, VT_CREATE_TOAST, doc, it) } ?: return false

            val statics = factory("Windows.UI.Notifications.ToastNotificationManager", IID_TOAST_MANAGER_STATICS, owned) ?: return false
            val notifier = outPointer("CreateToastNotifierWithId", owned) { out ->
                withHString(AUMID) { call(statics, VT_CREATE_NOTIFIER_WITH_ID, it, out) }
            } ?: return false

            val hr = call(notifier, VT_SHOW, toast)
            return if (hr < 0) fail("Show", hr) else true
        } finally {
            owned.asReversed().forEach { runCatching { call(it, VT_RELEASE) } }
            // RoInitialize 成功（含 S_FALSE）就必须在同一线程配平；RPC_E_CHANGED_MODE 不是本次拿到的初始化
            if (hrInit >= 0) runCatching { Combase.INSTANCE.RoUninitialize() }
        }
    }

    private fun activate(className: String, owned: MutableList<Pointer>): Pointer? =
        withHString(className) { hs ->
            val out = PointerByReference()
            val hr = Combase.INSTANCE.RoActivateInstance(hs, out)
            if (hr < 0) { fail("RoActivateInstance($className)", hr); null } else out.value.also { owned += it }
        }

    private fun factory(className: String, iid: Guid.GUID, owned: MutableList<Pointer>): Pointer? =
        withHString(className) { hs ->
            val out = PointerByReference()
            val hr = Combase.INSTANCE.RoGetActivationFactory(hs, iid, out)
            if (hr < 0) { fail("RoGetActivationFactory($className)", hr); null } else out.value.also { owned += it }
        }

    private fun queryInterface(obj: Pointer, iid: Guid.GUID, owned: MutableList<Pointer>): Pointer? {
        val out = PointerByReference()
        val hr = call(obj, VT_QUERY_INTERFACE, iid, out)
        if (hr < 0) { fail("QueryInterface", hr); return null }
        return out.value.also { owned += it }
    }

    private inline fun outPointer(what: String, owned: MutableList<Pointer>, block: (PointerByReference) -> Int): Pointer? {
        val out = PointerByReference()
        val hr = block(out)
        if (hr < 0) { fail(what, hr); return null }
        return out.value.also { owned += it }
    }

    private fun fail(what: String, hr: Int): Boolean {
        Log.w(TAG, "$what 失败：HRESULT 0x${Integer.toHexString(hr)}") // l10n-ignore // l10n-ignore
        return false
    }

    private fun <T> withHString(s: String, block: (Pointer) -> T): T {
        val out = PointerByReference()
        val hr = Combase.INSTANCE.WindowsCreateString(WString(s), s.length, out)
        check(hr >= 0) { "WindowsCreateString 0x${Integer.toHexString(hr)}" }
        return try { block(out.value) } finally { Combase.INSTANCE.WindowsDeleteString(out.value) }
    }

    /** 调 COM 对象的第 [index] 个虚函数（第一个参数永远是对象自己）。 */
    private fun call(obj: Pointer, index: Int, vararg args: Any): Int {
        val fn = obj.getPointer(0).getPointer(index.toLong() * Native.POINTER_SIZE)
        return Function.getFunction(fn, Function.ALT_CONVENTION).invokeInt(arrayOf<Any>(obj, *args))
    }

    private fun setProcessAumid(): Boolean = runCatching {
        Shell32Aumid.INSTANCE.SetCurrentProcessExplicitAppUserModelID(WString(AUMID)) >= 0
    }.getOrDefault(false)

    private interface Combase : Library {
        fun RoInitialize(initType: Int): Int
        fun RoUninitialize()
        fun RoActivateInstance(activatableClassId: Pointer, instance: PointerByReference): Int
        fun RoGetActivationFactory(activatableClassId: Pointer, iid: Guid.GUID, factory: PointerByReference): Int
        fun WindowsCreateString(sourceString: WString, length: Int, string: PointerByReference): Int
        fun WindowsDeleteString(string: Pointer): Int

        companion object {
            val INSTANCE: Combase by lazy { Native.load("combase", Combase::class.java) }
        }
    }

    private interface Shell32Aumid : Library {
        fun SetCurrentProcessExplicitAppUserModelID(appId: WString): Int

        companion object {
            val INSTANCE: Shell32Aumid by lazy { Native.load("shell32", Shell32Aumid::class.java) }
        }
    }

    companion object {
        private const val TAG = "WindowsToast"

        /** 固定的应用标识；安装器建的快捷方式与注册表项用同一个值。 */
        const val AUMID = "XJTU.DaizongBox"

        /** 开始菜单里的快捷方式文件名。 */
        const val SHORTCUT_NAME = "岱宗盒子.lnk" // l10n-ignore // l10n-ignore

        private const val RO_INIT_MULTITHREADED = 1
        private const val RPC_E_CHANGED_MODE = 0x80010106.toInt()

        private const val VT_QUERY_INTERFACE = 0
        private const val VT_RELEASE = 2
        private const val VT_LOAD_XML = 6
        private const val VT_CREATE_TOAST = 6
        private const val VT_CREATE_NOTIFIER_WITH_ID = 7
        private const val VT_SHOW = 6

        private val IID_XML_DOCUMENT_IO = Guid.GUID("{6CD0E74E-EE65-4489-9EBF-CA43E87BA637}")
        private val IID_XML_DOCUMENT = Guid.GUID("{F7F3A506-1E87-42D6-BCFB-B8C809FA5494}")
        private val IID_TOAST_FACTORY = Guid.GUID("{04124B20-82C6-4229-B109-FD9ED4662B53}")
        private val IID_TOAST_MANAGER_STATICS = Guid.GUID("{50AC103F-D235-4598-BBEF-98FE4D1A3AD4}")

        /** 用户级与公共的开始菜单「程序」目录（含一层子文件夹）。 */
        fun defaultShortcutDirs(): List<File> {
            val roots = listOfNotNull(
                System.getenv("APPDATA")?.let { File(it, "Microsoft/Windows/Start Menu/Programs") },
                System.getenv("ProgramData")?.let { File(it, "Microsoft/Windows/Start Menu/Programs") },
            )
            return roots.flatMap { root -> listOf(root) + (root.listFiles { f -> f.isDirectory }?.toList().orEmpty()) }
        }
    }
}
