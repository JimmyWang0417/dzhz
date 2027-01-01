package com.xjtu.toolbox.platform

internal const val MAX_ASSET_SECRET_BYTES = 1023

internal class InvalidAssetData : IllegalStateException("Invalid account asset data")

/** Stores opaque UTF-8 with callers serializing reads, writes and removals. */
internal class AssetChunks(private val storage: Storage) {
    interface Storage {
        // Return null only for an absent asset. Return a copy the caller can clear.
        fun readSecret(alias: String): ByteArray?
        fun writeSecret(alias: String, secret: ByteArray, group: String? = null)
        fun removeSecret(alias: String)
        fun removeGroup(group: String)
    }

    fun read(key: String): String? {
        val root = storage.readSecret(key) ?: return null
        try {
            val pointer = root.readPointer()
            return when {
                pointer != null -> readChunks(key, pointer)
                root[0] == EMPTY_STRING -> ""
                else -> root.decodeToString(throwOnInvalidSequence = true)
            }
        } finally {
            root.fill(0)
        }
    }

    fun write(key: String, value: String) {
        val bytes = if (value.isEmpty()) {
            byteArrayOf(EMPTY_STRING)
        } else {
            value.encodeToByteArray(throwOnInvalidSequence = true)
        }
        try {
            if (bytes.size <= MAX_ASSET_SECRET_BYTES) {
                publish(key, bytes)
                discardGroup(group(key, 0))
                discardGroup(group(key, 1))
            } else {
                writeChunks(key, bytes)
            }
        } finally {
            bytes.fill(0)
        }
    }

    fun remove(key: String) {
        storage.removeSecret(key)
        discardGroup(group(key, 0))
        discardGroup(group(key, 1))
    }

    private fun writeChunks(key: String, bytes: ByteArray) {
        val root = storage.readSecret(key)
        val previous = try {
            root?.readPointer()
        } finally {
            root?.fill(0)
        }
        val slot = if (previous?.slot == 0) 1 else 0
        val stagedGroup = group(key, slot)
        storage.removeGroup(stagedGroup)
        try {
            for (index in 0..(bytes.lastIndex / MAX_ASSET_SECRET_BYTES)) {
                val offset = index * MAX_ASSET_SECRET_BYTES
                val size = minOf(MAX_ASSET_SECRET_BYTES, bytes.size - offset)
                val chunk = bytes.copyOfRange(offset, offset + size)
                val alias = chunkAlias(stagedGroup, index)
                try {
                    storage.writeSecret(alias, chunk, stagedGroup)
                    val verified = storage.readSecret(alias)
                    try {
                        if (verified?.contentEquals(chunk) != true) throw InvalidAssetData()
                    } finally {
                        verified?.fill(0)
                    }
                } finally {
                    chunk.fill(0)
                }
            }
        } catch (failure: Exception) {
            discardGroup(stagedGroup)
            throw failure
        }

        publish(key, Pointer(slot, bytes.size, bytes.crc32()).encode())
        discardGroup(group(key, 1 - slot))
    }

    private fun publish(key: String, secret: ByteArray) {
        try {
            storage.writeSecret(key, secret)
        } catch (failure: Exception) {
            // A failed reply may follow a committed write. Keep both slots unless we can confirm it.
            val stored = try {
                storage.readSecret(key)
            } catch (_: Exception) {
                null
            }
            try {
                if (stored?.contentEquals(secret) != true) throw failure
            } finally {
                stored?.fill(0)
            }
        }
    }

    private fun readChunks(key: String, pointer: Pointer): String {
        val group = group(key, pointer.slot)
        val chunks = mutableListOf<ByteArray>()
        var remaining = pointer.size
        try {
            // Check the actual chunks before allocating from the persisted length.
            while (remaining > 0) {
                val chunk = storage.readSecret(chunkAlias(group, chunks.size)) ?: throw InvalidAssetData()
                chunks.add(chunk)
                val size = minOf(remaining, MAX_ASSET_SECRET_BYTES)
                if (chunk.size != size) throw InvalidAssetData()
                remaining -= size
            }
            val bytes = ByteArray(pointer.size)
            try {
                for ((index, chunk) in chunks.withIndex()) {
                    chunk.copyInto(bytes, index * MAX_ASSET_SECRET_BYTES)
                }
                if (bytes.crc32() != pointer.checksum) throw InvalidAssetData()
                return bytes.decodeToString(throwOnInvalidSequence = true)
            } finally {
                bytes.fill(0)
            }
        } finally {
            for (chunk in chunks) chunk.fill(0)
        }
    }

    private fun discardGroup(group: String) {
        try {
            storage.removeGroup(group)
        } catch (_: Exception) {
            // Cleanup must preserve the write outcome. A later write or removal can reclaim this slot.
        }
    }

    private data class Pointer(val slot: Int, val size: Int, val checksum: Int) {
        // 0xFE, slot, big-endian byte length, big-endian CRC-32.
        fun encode(): ByteArray = ByteArray(POINTER_BYTES).also {
            it[0] = POINTER_MARKER
            it[1] = slot.toByte()
            it.writeInt(2, size)
            it.writeInt(6, checksum)
        }
    }

    private fun ByteArray.readPointer(): Pointer? {
        if (size !in 1..MAX_ASSET_SECRET_BYTES) throw InvalidAssetData()
        if (this[0] == EMPTY_STRING && size != 1) throw InvalidAssetData()
        if (this[0] != POINTER_MARKER) return null
        if (size != POINTER_BYTES) throw InvalidAssetData()
        val slot = this[1].toInt()
        val length = readInt(2)
        if (slot !in 0..1 || length <= MAX_ASSET_SECRET_BYTES) throw InvalidAssetData()
        return Pointer(slot, length, readInt(6))
    }

    private fun group(key: String, slot: Int) = "chunks:$key:$slot"
    private fun chunkAlias(group: String, index: Int) = "$group:$index"

    private companion object {
        // These bytes are outside valid UTF-8. Keep the legacy empty string sentinel.
        const val EMPTY_STRING: Byte = -1
        const val POINTER_MARKER: Byte = -2
        const val POINTER_BYTES = 10
    }
}

private fun ByteArray.readInt(offset: Int): Int {
    var number = 0
    for (index in offset until offset + 4) {
        number = (number shl 8) or (this[index].toInt() and 0xff)
    }
    return number
}

private fun ByteArray.writeInt(offset: Int, number: Int) {
    for (index in 0..3) {
        val shift = 24 - 8 * index
        this[offset + index] = (number ushr shift).toByte()
    }
}

// CRC-32/ISO-HDLC checks the assembled bytes. Asset Store protects the secrets.
private fun ByteArray.crc32(): Int {
    var crc = -1
    for (byte in this) {
        crc = crc xor (byte.toInt() and 0xff)
        repeat(8) {
            val mask = if (crc.and(1) != 0) 0xedb88320.toInt() else 0
            crc = (crc ushr 1) xor mask
        }
    }
    return crc.inv()
}
