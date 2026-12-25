package com.xjtu.toolbox.archive.sync

import com.xjtu.toolbox.archive.ArchiveFile
import com.xjtu.toolbox.archive.ArchivePaths
import com.xjtu.toolbox.util.Sha256

/** 普通文本文件与二进制媒体文件的三方合并及待上传 Blob 计算。 */
internal object SyncFileAndBlobMerger {

    data class PlainOutput(
        val mergedFiles: List<ArchiveFile>,
        val mutations: List<FileMutation>,
        val hashes: Map<String, String>,
        val remoteChanged: Boolean,
    )

    data class BinOutput(
        val mutations: List<BinaryMutation>,
        val hashes: Map<String, String>,
        val blobRefs: Map<String, SyncBlobRef>,
        val remoteChanged: Boolean,
    )

    fun mergePlainFiles(
        baseFiles: Map<String, String>,
        localFiles: List<ArchiveFile>,
        remoteFiles: List<ArchiveFile>,
    ): PlainOutput {
        val local = localFiles.filterNot { SyncSessionMerger.isSessionFile(it.relPath) || SyncRowMerger.isAnyRowFamily(it.relPath) }
            .associateBy { SyncValueCodec.fileKey(it.suffix, it.relPath) }
        val remote = remoteFiles.filterNot { SyncSessionMerger.isSessionFile(it.relPath) || SyncRowMerger.isAnyRowFamily(it.relPath) }
            .associateBy { SyncValueCodec.fileKey(it.suffix, it.relPath) }
        val merged = mutableListOf<ArchiveFile>()
        val mutations = mutableListOf<FileMutation>()
        val hashes = linkedMapOf<String, String>()
        var remoteChanged = false
        for (fk in (local.keys + remote.keys).distinct().sorted()) {
            val l = local[fk]
            val r = remote[fk]
            val winner = SyncSessionMerger.pickTextWinner(
                baseFiles[fk], l?.content, l?.content?.let(SyncValueCodec::hashString), null,
                r?.content, r?.content?.let(SyncValueCodec::hashString), null,
            )
            val meta = l ?: r ?: continue
            if (winner == null) {
                if (l != null) mutations += FileMutation(meta.suffix, meta.relPath, null)
                if (r != null) remoteChanged = true
            } else {
                merged += ArchiveFile(meta.suffix, meta.relPath, winner)
                hashes[fk] = SyncValueCodec.hashString(winner)
                if (l?.content != winner) mutations += FileMutation(meta.suffix, meta.relPath, winner)
                if (r?.content != winner) remoteChanged = true
            }
        }
        return PlainOutput(merged, mutations, hashes, remoteChanged)
    }

    fun mergeBinaries(
        base: Map<String, String>,
        local: SyncBundle,
        remote: SyncBundle,
        syncMedia: Boolean,
        supportsBinaryFiles: Boolean = true,
    ): BinOutput {
        if (!syncMedia || !supportsBinaryFiles) {
            val kept = remote.blobRefs.filterValues { it.kind == SyncValueCodec.KIND_BINARY_FILE }
            return BinOutput(emptyList(), base, kept, remoteChanged = false)
        }
        val lByKey = local.binaryFiles.associateBy { SyncValueCodec.fileKey(it.suffix, it.relPath) }
        val rByKey = remote.binaryFiles.associateBy { SyncValueCodec.fileKey(it.suffix, it.relPath) }
        val mutations = mutableListOf<BinaryMutation>()
        val hashes = linkedMapOf<String, String>()
        val refs = linkedMapOf<String, SyncBlobRef>()
        var remoteChanged = false
        for (bk in (lByKey.keys + rByKey.keys).distinct().sorted()) {
            val l = lByKey[bk]
            val r = rByKey[bk]
            val lSha = l?.bytes?.let(Sha256::hex)
            val rSha = r?.bytes?.let(Sha256::hex)
            val winnerSha = pickBinSha(base[bk], lSha, rSha)
            val meta = l ?: r ?: continue
            if (winnerSha == null) {
                if (l != null) mutations += BinaryMutation(meta.suffix, meta.relPath, null)
                if (r != null) remoteChanged = true
                continue
            }
            val bytes = (if (winnerSha == lSha) l?.bytes else r?.bytes) ?: continue
            hashes[bk] = winnerSha
            val path = ArchivePaths.filePath(meta.suffix, meta.relPath)
            refs[SyncValueCodec.blobRefKey(SyncValueCodec.KIND_BINARY_FILE, path)] = SyncBlobRef(
                kind = SyncValueCodec.KIND_BINARY_FILE,
                key = path,
                sha256 = winnerSha,
                size = bytes.size.toLong(),
                mime = SyncValueCodec.mimeForPath(meta.relPath),
            )
            if (lSha != winnerSha) mutations += BinaryMutation(meta.suffix, meta.relPath, bytes)
            if (rSha != winnerSha) remoteChanged = true
        }
        return BinOutput(mutations, hashes, refs, remoteChanged)
    }

    fun computeUploads(
        mergedRefs: Map<String, SyncBlobRef>,
        remoteRefs: Map<String, SyncBlobRef>,
        allBlobs: Map<String, ByteArray>,
    ): Map<String, ByteArray> {
        val remoteShas = remoteRefs.values.mapTo(HashSet()) { it.sha256 }
        val uploads = linkedMapOf<String, ByteArray>()
        mergedRefs.values.forEach { ref ->
            if (ref.sha256 !in remoteShas) {
                allBlobs[ref.sha256]?.let { uploads[ref.sha256] = it }
            }
        }
        return uploads
    }

    private fun pickBinSha(b: String?, l: String?, r: String?): String? = when {
        l == null && r == null -> null
        l == null -> if (b != null && b == r) null else r
        r == null -> if (b != null && b == l) null else l
        l == r -> l
        b != null && l == b -> r
        else -> l
    }
}
