@file:OptIn(kotlin.js.ExperimentalWasmJsInterop::class)

package com.xjtu.toolbox.web

import com.xjtu.toolbox.archive.ArchivePaths
import com.xjtu.toolbox.platform.base64UrlDecode
import com.xjtu.toolbox.platform.base64UrlEncode
import com.xjtu.toolbox.util.AppJson
import com.xjtu.toolbox.web.l10n.WebStrings
import kotlinx.coroutines.CompletableDeferred
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

/** Web 这一端档案的传输那一半。 */
internal object WebArchiveIo {

    /** 与 `:app` 的 `AppArchiveUx.ARCHIVE_MIME` 一致。 */
    const val ARCHIVE_MIME = "application/zip"

    /** 下载的文件名（与 `:app` 一致）。 */
    const val DEFAULT_FILE_NAME = "xjtu-toolbox-archive.zip"

    const val MAX_ZIP_ENTRIES = 2_000
    const val MAX_ZIP_TOTAL_BYTES = 64 * 1024 * 1024

    private const val EOCD_SIG = 0x06054b50L
    private const val CD_SIG = 0x02014b50L
    private const val EOCD_MIN_SIZE = 22
    private const val CD_HEADER_SIZE = 46
    private const val MAX_COMMENT_SIZE = 65535

    private val CRC_TABLE = IntArray(256) { i ->
        var c = i
        repeat(8) { c = if (c and 1 != 0) 0xEDB88320.toInt() xor (c ushr 1) else c ushr 1 }
        c
    }

    /** 纯 Kotlin CRC32 + STORE(method=0) ZIP32 编码（零依赖、固定 mtime=0，字节确定性）。 */
    fun zipBytes(entries: Map<String, ByteArray>): ByteArray {
        val strings = WebStrings.current
        require(entries.size <= 0xFFFF) { strings.archiveIoTooManyEntries }
        val local = LeBuf()
        val cd = LeBuf()
        var offset = 0L
        entries.forEach { (name, data) ->
            require(ArchivePaths.isSafeRelativePath(name)) { strings.archiveIoIllegalPath(name) }
            val nameBytes = name.encodeToByteArray()
            require(nameBytes.size <= 0xFFFF) { strings.archiveIoNameTooLong(name) }
            val size = data.size.toLong()
            require(offset + 30L + nameBytes.size + size <= 0xFFFFFFFFL) { strings.archiveIoZip32Overflow }
            val crc = crc32(data)
            val lOff = offset.toInt()
            local.u32(0x04034b50).u16(20).u16(0x0800).u16(0).u16(0).u16(0x0021)
                .u32(crc).u32(data.size).u32(data.size).u16(nameBytes.size).u16(0)
                .bytes(nameBytes).bytes(data)
            cd.u32(0x02014b50).u16(20).u16(20).u16(0x0800).u16(0).u16(0).u16(0x0021)
                .u32(crc).u32(data.size).u32(data.size).u16(nameBytes.size).u16(0).u16(0).u16(0).u16(0)
                .u32(0).u32(lOff).bytes(nameBytes)
            offset += 30L + nameBytes.size + size
        }
        val cdBytes = cd.toByteArray()
        require(offset + cdBytes.size + 22L <= 0xFFFFFFFFL) { strings.archiveIoZip32Overflow }
        val out = LeBuf()
        out.bytes(local.toByteArray()).bytes(cdBytes)
        out.u32(0x06054b50).u16(0).u16(0).u16(entries.size).u16(entries.size)
            .u32(cdBytes.size).u32(offset.toInt()).u16(0)
        return out.toByteArray()
    }

    /** 异步有界解压（STORE 与 DEFLATE 均支持，复用浏览器 `DecompressionStream` 并校验安全路径、长度与 CRC32）。 */
    suspend fun unzipBytes(
        zipBytes: ByteArray,
        maxEntries: Int = MAX_ZIP_ENTRIES,
        maxTotalBytes: Int = MAX_ZIP_TOTAL_BYTES,
    ): Result<Map<String, ByteArray>> {
        if (zipBytes.isEmpty()) return Result.failure(IllegalArgumentException(WebStrings.current.archiveIoEmptyZip))
        val expected = runCatching { parseCentralDirectory(zipBytes, maxEntries) }.getOrElse {
            return Result.failure(it)
        }
        val deferred = CompletableDeferred<String>()
        unzipZipBase64Async(base64UrlEncode(zipBytes), maxEntries, maxTotalBytes) { payload ->
            if (!deferred.isCompleted) deferred.complete(payload)
        }
        val decoded = decodeUnzipPayload(deferred.await()).getOrElse {
            return Result.failure(it)
        }
        return runCatching {
            verifyDecodedEntries(expected, decoded)
            decoded
        }
    }

    internal fun decodeUnzipPayload(payload: String): Result<Map<String, ByteArray>> = runCatching {
        val strings = WebStrings.current
        val obj = AppJson.parseToJsonElement(payload) as? JsonObject ?: error(strings.archiveIoUnzipNotJson)
        (obj["error"] as? JsonPrimitive)?.content?.let { error(it) }
        val rawEntries = obj["entries"] as? JsonObject ?: error(strings.archiveIoNoEntries)
        val out = linkedMapOf<String, ByteArray>()
        rawEntries.forEach { (name, value) ->
            require(ArchivePaths.isSafeRelativePath(name)) { strings.archiveIoZipIllegalPath(name) }
            val b64 = (value as? JsonPrimitive)?.content ?: error(strings.archiveIoInvalidEntryFormat(name))
            out[name] = base64UrlDecode(b64) ?: error(strings.archiveIoEntryDecodeFailed(name))
        }
        out
    }

    private data class CdEntry(
        val crc32: Long,
        val compressedSize: Long,
        val uncompressedSize: Long,
    )

    private fun u16(b: ByteArray, off: Int): Int =
        (b[off].toInt() and 0xFF) or ((b[off + 1].toInt() and 0xFF) shl 8)

    private fun u32(b: ByteArray, off: Int): Long =
        u16(b, off).toLong() or (u16(b, off + 2).toLong() shl 16)

    private fun findEocd(zipBytes: ByteArray): Int {
        val lowest = maxOf(0, zipBytes.size - EOCD_MIN_SIZE - MAX_COMMENT_SIZE)
        for (i in zipBytes.size - EOCD_MIN_SIZE downTo lowest) {
            if (u32(zipBytes, i) == EOCD_SIG && u16(zipBytes, i + 20) == zipBytes.size - i - EOCD_MIN_SIZE) {
                return i
            }
        }
        throw IllegalArgumentException(WebStrings.current.archiveIoMissingEocd)
    }

    private fun parseCentralDirectory(zipBytes: ByteArray, maxEntries: Int): Map<String, CdEntry> {
        val strings = WebStrings.current
        val eocd = findEocd(zipBytes)
        val count = u16(zipBytes, eocd + 10)
        val cdOffsetLong = u32(zipBytes, eocd + 16)
        val cdSizeLong = u32(zipBytes, eocd + 12)
        val cdValid = u32(zipBytes, eocd + 4) == 0L &&
            u16(zipBytes, eocd + 8) == count &&
            count <= maxEntries &&
            cdOffsetLong <= eocd.toLong() &&
            cdOffsetLong + cdSizeLong == eocd.toLong()
        require(cdValid) { strings.archiveIoDirCorrupted }

        val entries = linkedMapOf<String, CdEntry>()
        var off = cdOffsetLong.toInt()
        repeat(count) {
            val (name, recordLen, entry) = readCentralEntry(zipBytes, off, eocd)
            off += recordLen
            if (name.endsWith('/')) {
                require(entry.compressedSize == 0L && entry.uncompressedSize == 0L) { strings.archiveIoDirEntryInvalid(name) }
                return@repeat
            }
            require(ArchivePaths.isSafeRelativePath(name)) { strings.archiveIoZipIllegalPath(name) }
            require(name !in entries) { strings.archiveIoDuplicateEntry(name) }
            entries[name] = entry
        }
        require(off == eocd) { strings.archiveIoDirLengthMismatch }
        return entries
    }

    private fun readCentralEntry(zipBytes: ByteArray, off: Int, eocd: Int): Triple<String, Int, CdEntry> {
        val strings = WebStrings.current
        require(off <= eocd - CD_HEADER_SIZE && u32(zipBytes, off) == CD_SIG) { strings.archiveIoDirRecordCorrupted }
        val crc = u32(zipBytes, off + 16)
        val compressedSize = u32(zipBytes, off + 20)
        val uncompressedSize = u32(zipBytes, off + 24)
        val nameLen = u16(zipBytes, off + 28)
        val recordLen = CD_HEADER_SIZE + nameLen + u16(zipBytes, off + 30) + u16(zipBytes, off + 32)
        require(nameLen > 0 && recordLen <= eocd - off) { strings.archiveIoDirHeaderUnsupported }
        val name = try {
            zipBytes.decodeToString(off + CD_HEADER_SIZE, off + CD_HEADER_SIZE + nameLen, throwOnInvalidSequence = true)
        } catch (e: CharacterCodingException) {
            throw IllegalArgumentException(strings.archiveIoFilenameEncodingInvalid, e)
        }
        return Triple(name, recordLen, CdEntry(crc, compressedSize, uncompressedSize))
    }

    private fun verifyDecodedEntries(expected: Map<String, CdEntry>, decoded: Map<String, ByteArray>) {
        val strings = WebStrings.current
        require(decoded.size == expected.size) { strings.archiveIoEntryCountMismatch }
        decoded.forEach { (name, data) ->
            val entry = expected[name] ?: throw IllegalArgumentException(strings.archiveIoDirMissingEntry(name))
            require(data.size.toLong() == entry.uncompressedSize) { strings.archiveIoEntryLengthMismatch(name) }
            val actualCrc = crc32(data).toLong() and 0xFFFFFFFFL
            require(actualCrc == entry.crc32) { strings.archiveIoEntryCrcMismatch(name) }
        }
    }

    private fun crc32(data: ByteArray): Int {
        var c = -1
        for (b in data) c = CRC_TABLE[(c xor b.toInt()) and 0xFF] xor (c ushr 8)
        return c xor -1
    }

    private class LeBuf {
        private var buf = ByteArray(256)
        private var len = 0
        private fun grow(add: Int) {
            if (len + add <= buf.size) return
            var n = buf.size * 2
            while (n < len + add) n *= 2
            buf = buf.copyOf(n)
        }
        fun u16(v: Int) = apply { grow(2); buf[len++] = v.toByte(); buf[len++] = (v ushr 8).toByte() }
        fun u32(v: Int) = apply { u16(v); u16(v ushr 16) }
        fun bytes(b: ByteArray) = apply { grow(b.size); b.copyInto(buf, len); len += b.size }
        fun toByteArray(): ByteArray = buf.copyOf(len)
    }

    /** 档案字节映射 → 浏览器下载（同步：把映射交给 JS 那一侧组装 zip 并点一次下载锚点）。 */
    fun download(entries: Map<String, String>, fileName: String = DEFAULT_FILE_NAME) {
        downloadZip(fileName, entriesToJson(entries))
    }

    /** `<input type=file>` 选一份 zip → 内存里解 → [PickedArchive]。 */
    fun pick(onPicked: (PickedArchive) -> Unit) {
        pickArchiveFile(ARCHIVE_MIME) { fileName, payload ->
            onPicked(decodePicked(fileName, payload))
        }
    }

    /** 档案字节映射 → 交回给 JS 的那份 JSON（`{"<档案内相对路径>": "<字节>"}`）。 */
    internal fun entriesToJson(entries: Map<String, String>): String =
        JsonObject(entries.entries.associate { it.key to JsonPrimitive(it.value) }).toString()

    /** JS 交回来的 JSON 信封 → [PickedArchive]（`{"entries": {...}}` 或 `{"error": "..."}`）。 */
    internal fun decodePicked(fileName: String, payload: String): PickedArchive {
        val strings = WebStrings.current
        val obj = runCatching { AppJson.parseToJsonElement(payload) as? JsonObject }.getOrNull()
            ?: return PickedArchive.Failed(fileName, strings.archiveIoPickedNotJson)
        (obj["error"] as? JsonPrimitive)?.content?.let { return PickedArchive.Failed(fileName, it) }
        val entries = (obj["entries"] as? JsonObject)
            ?.mapValues { (it.value as? JsonPrimitive)?.content ?: "" }
            ?: return PickedArchive.Failed(fileName, strings.archiveIoPickedNoEntries)
        return PickedArchive.Entries(fileName, entries)
    }
}

/** 选一份档案的结果：解出条目，或原因。 */
internal sealed interface PickedArchive {

    /** 解出来的档案：`entries` 就是「档案内相对路径 → 字节」（含 `manifest.json`）。 */
    data class Entries(val fileName: String, val entries: Map<String, String>) : PickedArchive

    /** 没选文件 / 不是 zip / 解不开 / 压缩方式不认识。 */
    data class Failed(val fileName: String, val reason: String) : PickedArchive
}

/** 组装 zip 并下载（浏览器 API 全在这一段里）。 */
@JsFun(
    """
(fileName, entriesJson) => {
  const entries = JSON.parse(entriesJson);
  const enc = new TextEncoder();
  const table = new Uint32Array(256);
  for (let i = 0; i < 256; i++) {
    let c = i;
    for (let k = 0; k < 8; k++) { c = (c & 1) ? (0xEDB88320 ^ (c >>> 1)) : (c >>> 1); }
    table[i] = c >>> 0;
  }
  const crc32 = (u8) => {
    let c = 0xFFFFFFFF;
    for (let i = 0; i < u8.length; i++) { c = table[(c ^ u8[i]) & 0xFF] ^ (c >>> 8); }
    return (c ^ 0xFFFFFFFF) >>> 0;
  };
  const parts = [];
  const central = [];
  let offset = 0;
  const keys = Object.keys(entries);
  for (let n = 0; n < keys.length; n++) {
    const name = keys[n];
    const nameBytes = enc.encode(name);
    const data = enc.encode(entries[name]);
    const crc = crc32(data);
    const local = new Uint8Array(30 + nameBytes.length);
    const lv = new DataView(local.buffer);
    lv.setUint32(0, 0x04034b50, true);
    lv.setUint16(4, 20, true);
    lv.setUint16(6, 0x0800, true);
    lv.setUint16(8, 0, true);
    lv.setUint16(10, 0, true);
    lv.setUint16(12, 0x0021, true);
    lv.setUint32(14, crc, true);
    lv.setUint32(18, data.length, true);
    lv.setUint32(22, data.length, true);
    lv.setUint16(26, nameBytes.length, true);
    lv.setUint16(28, 0, true);
    local.set(nameBytes, 30);
    parts.push(local);
    parts.push(data);
    const cd = new Uint8Array(46 + nameBytes.length);
    const cv = new DataView(cd.buffer);
    cv.setUint32(0, 0x02014b50, true);
    cv.setUint16(4, 20, true);
    cv.setUint16(6, 20, true);
    cv.setUint16(8, 0x0800, true);
    cv.setUint16(10, 0, true);
    cv.setUint16(12, 0, true);
    cv.setUint16(14, 0x0021, true);
    cv.setUint32(16, crc, true);
    cv.setUint32(20, data.length, true);
    cv.setUint32(24, data.length, true);
    cv.setUint16(28, nameBytes.length, true);
    cv.setUint16(30, 0, true);
    cv.setUint16(32, 0, true);
    cv.setUint16(34, 0, true);
    cv.setUint16(36, 0, true);
    cv.setUint32(38, 0, true);
    cv.setUint32(42, offset, true);
    cd.set(nameBytes, 46);
    central.push(cd);
    offset += local.length + data.length;
  }
  let cdSize = 0;
  for (let i = 0; i < central.length; i++) { cdSize += central[i].length; }
  const eocd = new Uint8Array(22);
  const ev = new DataView(eocd.buffer);
  ev.setUint32(0, 0x06054b50, true);
  ev.setUint16(8, central.length, true);
  ev.setUint16(10, central.length, true);
  ev.setUint32(12, cdSize, true);
  ev.setUint32(16, offset, true);
  const blob = new Blob(parts.concat(central, [eocd]), { type: 'application/zip' });
  const url = URL.createObjectURL(blob);
  const a = document.createElement('a');
  a.href = url;
  a.download = fileName;
  a.style.display = 'none';
  document.body.appendChild(a);
  a.click();
  a.remove();
  setTimeout(() => URL.revokeObjectURL(url), 10000);
}
"""
)
external fun downloadZip(fileName: String, entriesJson: String)

/** 选一份 zip 并在内存里解开（`<input type=file>` + 中央目录解析 + `DecompressionStream`）。 */
@JsFun(
    """ // l10n-ignore
(accept, onPicked) => {
  const input = document.createElement('input');
  input.type = 'file';
  input.accept = accept;
  input.style.display = 'none';
  document.body.appendChild(input);
  const finish = (name, payload) => {
    try { input.remove(); } catch (e) { }
    onPicked(name, payload);
  };
  input.onchange = () => {
    const file = input.files && input.files[0];
    if (!file) { finish('', JSON.stringify({ error: '没有选择文件' })); return; }
    file.arrayBuffer().then(async (buf) => {
      try {
        const dv = new DataView(buf);
        let eocd = -1;
        const lowest = Math.max(0, buf.byteLength - 65558);
        for (let i = buf.byteLength - 22; i >= lowest; i--) {
          if (dv.getUint32(i, true) === 0x06054b50) { eocd = i; break; }
        }
        if (eocd < 0) { throw new Error('这不是 zip（没找到目录结尾）'); }
        const count = dv.getUint16(eocd + 10, true);
        let off = dv.getUint32(eocd + 16, true);
        const dec = new TextDecoder();
        const entries = Object.create(null);
        for (let n = 0; n < count; n++) {
          if (dv.getUint32(off, true) !== 0x02014b50) { throw new Error('zip 目录项损坏'); }
          const method = dv.getUint16(off + 10, true);
          const compSize = dv.getUint32(off + 20, true);
          const nameLen = dv.getUint16(off + 28, true);
          const extraLen = dv.getUint16(off + 30, true);
          const commentLen = dv.getUint16(off + 32, true);
          const localOff = dv.getUint32(off + 42, true);
          const entryName = dec.decode(new Uint8Array(buf, off + 46, nameLen));
          const lNameLen = dv.getUint16(localOff + 26, true);
          const lExtraLen = dv.getUint16(localOff + 28, true);
          const dataAt = localOff + 30 + lNameLen + lExtraLen;
          const raw = new Uint8Array(buf, dataAt, compSize);
          off += 46 + nameLen + extraLen + commentLen;
          if (entryName.charAt(entryName.length - 1) === '/') { continue; }
          if (method === 0) { entries[entryName] = dec.decode(raw); continue; }
          if (method !== 8) { throw new Error('不支持的压缩方式：' + method); }
          const stream = new Blob([raw]).stream().pipeThrough(new DecompressionStream('deflate-raw'));
          const plain = new Uint8Array(await new Response(stream).arrayBuffer());
          entries[entryName] = dec.decode(plain);
        }
        finish(file.name, JSON.stringify({ entries: entries }));
      } catch (e) {
        finish(file.name, JSON.stringify({ error: String((e && e.message) || e) }));
      }
    }, (e) => {
      finish(file.name, JSON.stringify({ error: '读文件失败：' + String((e && e.message) || e) }));
    });
  };
  input.click();
}
"""
)
external fun pickArchiveFile(accept: String, onPicked: (String, String) -> Unit)

/** 异步有界解压 Base64URL ZIP（STORE/DEFLATE，逐块统计解压总字节防 zip bomb）。 */
@JsFun(
    """ // l10n-ignore
(b,me,mt,cb)=>{(async()=>{
const n=b.replace(/-/g,'+').replace(/_/g,'/');
const r=atob(n+'='.repeat((4-n.length%4)%4));
const u=new Uint8Array(r.length);
for(let i=0;i<r.length;i++)u[i]=r.charCodeAt(i);
const v=new DataView(u.buffer);let e=-1;
for(let i=u.length-22;i>=Math.max(0,u.length-65557);i--)
if(v.getUint32(i,true)===0x06054b50&&v.getUint16(i+20,true)===u.length-i-22){e=i;break;}
if(e<0)throw Error('非ZIP');
const cnt=v.getUint16(e+10,true),cd=v.getUint32(e+16,true);
if(v.getUint32(e+4,true)||v.getUint16(e+8,true)!==cnt||cnt>me||cd>e||cd+v.getUint32(e+12,true)!==e)throw Error('目录超限或损坏');
const dec=new TextDecoder('utf-8',{fatal:true}),out=Object.create(null);
const enc=a=>{let s='';for(let i=0;i<a.length;i+=32768)s+=String.fromCharCode.apply(null,a.subarray(i,i+32768));return btoa(s).replace(/\+/g,'-').replace(/\//g,'_').replace(/=+$/g,'');};
let o=cd,tot=0;
for(let k=0;k<cnt;k++){
if(o+46>e||v.getUint32(o,true)!==0x02014b50)throw Error('目录项坏');
const fl=v.getUint16(o+8,true),m=v.getUint16(o+10,true),cs=v.getUint32(o+20,true),nl=v.getUint16(o+28,true);
const ex=46+nl+v.getUint16(o+30,true)+v.getUint16(o+32,true),lo=v.getUint32(o+42,true);
if((fl&~0x080e)||(m&&m!==8)||!nl||o+ex>e)throw Error('头不支持');
const nm=dec.decode(u.subarray(o+46,o+46+nl));o+=ex;
if(lo+30>cd||v.getUint32(lo,true)!==0x04034b50)throw Error('本地头坏');
const at=lo+30+v.getUint16(lo+26,true)+v.getUint16(lo+28,true);
if(at>cd||cs>cd-at)throw Error('越界');
if(nm.endsWith('/')){if(cs)throw Error('目录异常');continue;}
if(Object.prototype.hasOwnProperty.call(out,nm))throw Error('重名');
let pl=u.subarray(at,at+cs);
if(!m){tot+=pl.length;if(tot>mt)throw Error('超限');}else{
const rd=new Blob([pl]).stream().pipeThrough(new DecompressionStream('deflate-raw')).getReader(),ch=[];let ln=0;
for(;;){const q=await rd.read();if(q.done)break;tot+=q.value.length;ln+=q.value.length;if(tot>mt){try{await rd.cancel();}catch(_){}throw Error('超限');}ch.push(q.value);}
pl=new Uint8Array(ln);let p=0;for(const c of ch){pl.set(c,p);p+=c.length;}}
out[nm]=enc(pl);}
cb(JSON.stringify({entries:out}));
})().catch(x=>cb(JSON.stringify({error:String(x&&x.message||x)})));}
"""
)
external fun unzipZipBase64Async(b64: String, maxEntries: Int, maxTotal: Int, onDone: (String) -> Unit)
