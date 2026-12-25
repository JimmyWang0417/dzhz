package com.xjtu.toolbox.settings

import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.io.files.Path
import kotlinx.io.files.SystemFileSystem

/**
 * Use only the OS cache root. A host sharing that root with renderers or file handoffs
 * supplies the names of its disposable subdirectories. Never follow an alias to a sibling.
 */
suspend fun visitAppCache(
    root: String,
    clear: Boolean,
    directories: Set<String>? = null,
    include: (List<String>) -> Boolean = { true },
): Long {
    val fs = SystemFileSystem
    require(Path(root).isAbsolute && root.split('/').none { it == "." || it == ".." })
    val base = fs.resolve(Path(root))
    require(base.isAbsolute && base.parent != null && base.name.isNotBlank())
    val queue = ArrayDeque<Pair<Path, List<String>>>()
    queue.add(base to emptyList())
    var bytes = 0L
    while (queue.isNotEmpty()) {
        currentCoroutineContext().ensureActive()
        val (dir, prefix) = queue.removeFirst()
        if (!fs.exists(dir) || fs.resolve(dir) != dir) continue
        for (entry in fs.list(dir)) {
            currentCoroutineContext().ensureActive()
            if (entry.parent != dir) continue
            if (dir == base) {
                if (entry.name == "updates" || entry.name == "exports" || entry.name.startsWith("plugin_import_")) continue
                if (directories != null && entry.name !in directories) continue
            }
            val relative = prefix + entry.name
            if (entry.name.endsWith(".tmp") || !include(relative)) continue
            val metadata = fs.metadataOrNull(entry) ?: continue
            if (fs.resolve(entry) != entry) continue
            if (metadata.isDirectory) {
                queue.add(entry to relative)
            } else if (metadata.isRegularFile) {
                if (directories != null && dir == base) continue
                if (clear) fs.delete(entry, mustExist = false)
                bytes += metadata.size.coerceAtLeast(0L)
            }
        }
    }
    return bytes
}

/** Narrow a shared cache to the current owner's subdirectory without touching sibling accounts. */
fun cacheOwnerFilter(prefix: List<String>, owner: String): (List<String>) -> Boolean {
    require(prefix.isNotEmpty() && owner.isNotBlank())
    return { path -> path.size <= prefix.size || path.take(prefix.size) != prefix || path[prefix.size] == owner }
}
