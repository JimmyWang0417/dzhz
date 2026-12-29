package com.xjtu.toolbox.sports

import com.xjtu.toolbox.app.l10n.AppStrings
import android.content.Context
import android.content.SharedPreferences
import com.xjtu.toolbox.account.AccountContext
import com.xjtu.toolbox.util.toHex
import java.io.File
import java.io.FileOutputStream
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.security.MessageDigest

/** Publish a replacement only after writing and syncing it; failed clears leave the old file readable. */
internal class FileSportsWriteJournal(
    private val file: File,
    private val legacy: SharedPreferences? = null,
    private val replace: (File, File) -> Unit = { from, to ->
        Files.move(from.toPath(), to.toPath(), StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING)
    },
) : SportsWriteJournal() {
    override val coordinationKey: Any = file.canonicalPath
    override fun read(): String? = synchronized(lock) {
        if (file.exists()) file.readText() else legacy?.getString("pending", null)
    }

    override fun write(text: String) = synchronized(lock) {
        val parent = requireNotNull(file.parentFile)
        check(parent.isDirectory || parent.mkdirs()) { AppStrings.current.sportsWriteStoreCouldNotCreateRequestStatus }
        val temp = File.createTempFile(file.name, ".tmp", parent)
        try {
            FileOutputStream(temp).use {
                it.write(text.toByteArray(Charsets.UTF_8))
                it.fd.sync()
            }
            replace(temp, file)
        } finally { temp.delete() }
    }

    companion object { private val lock = Any() }
}

fun SportsWriteStore.Companion.forAccount(context: Context, accountId: String): SportsWriteStore {
    val name = "sports_pending_write${AccountContext.suffixFor(accountId)}"
    return SportsWriteStore(FileSportsWriteJournal(
        File(context.filesDir, "$name.json"),
        context.getSharedPreferences(name, Context.MODE_PRIVATE),
    )) { snapshot -> MessageDigest.getInstance("SHA-256").digest(snapshot).toHex() }
}
