package com.xjtu.toolbox.platform

import com.xjtu.toolbox.shared.data.l10n.SharedDataStrings
import com.sun.jna.Memory
import com.sun.jna.Native
import com.sun.jna.NativeLibrary
import com.sun.jna.Pointer
import com.sun.jna.ptr.PointerByReference
import java.io.File
import java.util.concurrent.ExecutionException
import java.util.concurrent.FutureTask
import java.util.concurrent.TimeUnit
import java.util.concurrent.TimeoutException

/** 经 libsecret 访问 Secret Service。每次调用都有超时，超时就取消并按暂时不可用处理。 */
internal class LibsecretKeyring(
    private val env: (String) -> String? = System::getenv,
    private val timeoutSeconds: Long = 20,
) : MasterKeyring {

    override fun lookup(): KeyLookup {
        // 没有会话总线时 GLib 会去自动拉起一个，提前挡住
        if (!hasSessionBus()) return KeyLookup.NoService(SharedDataStrings.current.platformLibsecretNoDbus)
        val api = try {
            libsecret
        } catch (e: LinkageError) {
            return KeyLookup.NoService(SharedDataStrings.current.platformLibsecretMissingDetail(e.message?.lineSequence()?.first().orEmpty()))
        }
        return try {
            call(api) { it.lookup() }
        } catch (e: GlibException) {
            if (e.meansNoService) KeyLookup.NoService(e.message!!) else KeyLookup.Unavailable(e.message!!)
        } catch (_: TimeoutException) {
            KeyLookup.Unavailable(SharedDataStrings.current.platformKeyringTimeoutSeconds(timeoutSeconds))
        }
    }

    override fun store(value: String) = try {
        call(libsecret) { it.store(value) }
    } catch (e: LinkageError) {
        throw SecretProtectionException(SharedDataStrings.current.platformLibsecretMissing, e)
    } catch (e: GlibException) {
        throw SecretProtectionException(e.message!!, e)
    } catch (e: TimeoutException) {
        throw SecretProtectionException(SharedDataStrings.current.platformKeyringTimeoutSeconds(timeoutSeconds), e)
    }

    private fun hasSessionBus(): Boolean =
        !env("DBUS_SESSION_BUS_ADDRESS").isNullOrBlank() ||
            env("XDG_RUNTIME_DIR")?.let { File(it, "bus").exists() } == true

    private fun <T> call(api: Libsecret, block: (Libsecret.Session) -> T): T {
        val session = api.Session()
        val task = FutureTask { session.use(block) }
        Thread(task, "libsecret").apply { isDaemon = true }.start()
        return try {
            task.get(timeoutSeconds, TimeUnit.SECONDS)
        } catch (e: TimeoutException) {
            // 同时收掉还开着的解锁框
            session.cancel()
            throw e
        } catch (_: InterruptedException) {
            session.cancel()
            Thread.currentThread().interrupt()
            throw TimeoutException(SharedDataStrings.current.commonWaitInterrupted)
        } catch (e: ExecutionException) {
            throw e.cause ?: e
        }
    }

    private companion object {
        val libsecret: Libsecret by lazy { Libsecret() }
    }
}

internal class GlibException(private val domain: String, private val code: Int, message: String) : Exception(message) {

    /** 总线连不上，或总线上没有 org.freedesktop.secrets。 */
    val meansNoService: Boolean
        get() = when (domain) {
            "g-dbus-error-quark" -> code in NO_PROVIDER
            "g-io-error-quark" -> code in NO_BUS
            else -> false
        }

    private companion object {
        /** SERVICE_UNKNOWN、NAME_HAS_NO_OWNER、NO_SERVER。 */
        val NO_PROVIDER = setOf(2, 3, 10)

        /** NOT_FOUND、CONNECTION_REFUSED。 */
        val NO_BUS = setOf(1, 39)
    }
}

/** libsecret 与 GLib 里用到的那几个函数；只用非变参版本。 */
private class Libsecret {
    private val secret = NativeLibrary.getInstance("libsecret-1.so.0")
    private val glib = NativeLibrary.getInstance("libglib-2.0.so.0")
    private val gobject = NativeLibrary.getInstance("libgobject-2.0.so.0")
    private val gio = NativeLibrary.getInstance("libgio-2.0.so.0")

    private fun NativeLibrary.pointer(name: String, vararg args: Any?): Pointer? = getFunction(name).invokePointer(args)
    private fun NativeLibrary.int(name: String, vararg args: Any?): Int = getFunction(name).invokeInt(args)
    private fun NativeLibrary.void(name: String, vararg args: Any?) = getFunction(name).invokeVoid(args)

    /** 原生侧只借用这几块内存，所以随对象活着。 */
    private fun cString(value: String): Memory {
        val bytes = value.encodeToByteArray()
        return Memory(bytes.size + 1L).apply {
            write(0, bytes, 0, bytes.size)
            setByte(bytes.size.toLong(), 0)
        }
    }

    private val schemaName = cString("top.dzhz.Credentials")
    private val applicationKey = cString("application")
    private val applicationValue = cString("xjtu-dzhz")
    private val purposeKey = cString("purpose")
    private val purposeValue = cString("credentials-v1")
    private val label = cString("岱宗盒子 凭据密钥") // l10n-ignore // l10n-ignore

    /** SecretSchema：名字、标志、最多 32 个「名字 + 类型」，其余为保留字段，全 0。 */
    private val schema = Memory(SCHEMA_BYTES).apply {
        clear()
        setPointer(0, schemaName)
        val pointer = Native.POINTER_SIZE.toLong()
        listOf(applicationKey, purposeKey).forEachIndexed { i, key -> setPointer(pointer * 2 + i * pointer * 2, key) }
    }

    private val attributes: Pointer = glib.pointer(
        "g_hash_table_new",
        glib.getFunction("g_str_hash"),
        glib.getFunction("g_str_equal"),
    )!!.also {
        glib.int("g_hash_table_insert", it, applicationKey, applicationValue)
        glib.int("g_hash_table_insert", it, purposeKey, purposeValue)
    }

    /** 一次带取消的调用。 */
    inner class Session : AutoCloseable {
        private val cancellable: Pointer = gio.pointer("g_cancellable_new")!!

        fun cancel() = gio.void("g_cancellable_cancel", cancellable)

        // 不释放 cancellable：超时那一侧可能正要用它，而一个进程里只会有寥寥几次
        override fun close() = Unit

        fun lookup(): KeyLookup {
            password()?.let { return KeyLookup.Found(it) }
            // 取消解锁时 lookup 返回空而不报错，与「没有」分不开，所以再看条目在不在
            if (itemExists()) return KeyLookup.Unavailable(SharedDataStrings.current.platformKeyringLocked)
            if (!unlockDefault()) return KeyLookup.Unavailable(SharedDataStrings.current.platformKeyringLocked)
            password()?.let { return KeyLookup.Found(it) }
            return if (itemExists()) KeyLookup.Unavailable(SharedDataStrings.current.platformKeyringEntryUnreadable) else KeyLookup.Absent
        }

        fun store(value: String) {
            val password = cString(value)
            try {
                val stored = checked { error ->
                    secret.int("secret_password_storev_sync", schema, attributes, null, label, password, cancellable, error)
                }
                if (stored == 0) throw GlibException("", 0, SharedDataStrings.current.platformKeyringRejected)
            } finally {
                password.clear()
            }
        }

        private fun password(): String? {
            val found = checked { error ->
                secret.pointer("secret_password_lookupv_sync", schema, attributes, cancellable, error)
            } ?: return null
            return try {
                found.getString(0, "UTF-8")
            } finally {
                secret.void("secret_password_free", found)
            }
        }

        /** 锁着的条目也算；不触发解锁。 */
        private fun itemExists(): Boolean {
            val items = checked { error ->
                secret.pointer("secret_service_search_sync", null, schema, attributes, SEARCH_ALL, cancellable, error)
            } ?: return false
            glib.void("g_list_free_full", items, gobject.getFunction("g_object_unref"))
            return true
        }

        /** 有的实现查不到锁着的条目，所以默认钥匙环解了锁才算查过；还没有默认钥匙环时由存入那一步新建。 */
        private fun unlockDefault(): Boolean {
            val collection = checked { error ->
                secret.pointer("secret_collection_for_alias_sync", null, "default", 0, cancellable, error)
            } ?: return true
            val list = glib.pointer("g_list_append", null, collection)
            try {
                if (secret.int("secret_collection_get_locked", collection) == 0) return true
                val unlocked = checked { error ->
                    secret.int("secret_service_unlock_sync", null, list, cancellable, null, error)
                }
                return unlocked > 0
            } finally {
                glib.void("g_list_free", list)
                gobject.void("g_object_unref", collection)
            }
        }

        private fun <T> checked(block: (PointerByReference) -> T): T {
            val error = PointerByReference()
            val result = block(error)
            val raised = error.value ?: return result
            // GError：guint32 domain、gint code、gchar* message
            val domain = glib.pointer("g_quark_to_string", raised.getInt(0))?.getString(0).orEmpty()
            val exception = GlibException(domain, raised.getInt(4), raised.getPointer(8)?.getString(0, "UTF-8").orEmpty())
            glib.void("g_error_free", raised)
            throw exception
        }
    }

    private companion object {
        const val SCHEMA_BYTES = 1024L
        const val SEARCH_ALL = 2
    }
}
