package org.isleofreveries.android

import java.io.Closeable
import java.io.EOFException
import java.io.File
import java.io.FileOutputStream
import java.io.RandomAccessFile

/**
 * Reader for the Construct 3 desktop asset bundle ("www/assets.dat", magic "c3ab")
 * shipped inside the PC / Steam copy of Isle of Reveries.
 *
 * The bundle starts with a 64-byte header ("c3ab", "fdir", entry count) followed by a
 * directory of records. Every regular record is:
 *
 *   u32 type | u8 nameLength | name (UTF-8) | u32 tag | u32 hash | u64 end | u64 nextSize | u64 nextSize
 *
 * "end" is the end offset of the current file inside the data blob; the next file starts
 * where the previous one ended. The final record has the ASCII tag "blob" followed by a
 * u64 with the total blob size, and names the last file (a media file stored at the end).
 * All integers are big-endian. The data blob starts right after that last record.
 */
class C3abBundle private constructor(
    private val raf: RandomAccessFile,
    val entries: List<Entry>,
    val dataOffset: Long,
    val blobSize: Long,
) : Closeable {

    class Entry(val name: String, val offset: Long, val size: Long)

    override fun close() {
        raf.close()
    }

    /** Extracts every file below [targetDir]. Calls [onProgress] with 0..1000. */
    fun extractAll(targetDir: File, onProgress: ((Int) -> Unit)? = null) {
        targetDir.mkdirs()
        val root = targetDir.canonicalFile
        var done = 0L
        var lastReported = -1
        val buffer = ByteArray(512 * 1024)
        for (entry in entries) {
            val out = File(root, entry.name).canonicalFile
            require(out.path.startsWith(root.path + File.separator)) { "unsafe path in bundle: ${entry.name}" }
            out.parentFile?.mkdirs()
            raf.seek(dataOffset + entry.offset)
            FileOutputStream(out).use { fos ->
                var left = entry.size
                while (left > 0) {
                    val n = raf.read(buffer, 0, minOf(buffer.size.toLong(), left).toInt())
                    if (n < 0) throw EOFException("truncated bundle while reading ${entry.name}")
                    fos.write(buffer, 0, n)
                    left -= n
                    done += n
                }
            }
            val pct = if (blobSize <= 0) 1000 else ((done * 1000) / blobSize).toInt().coerceIn(0, 1000)
            if (pct != lastReported) {
                lastReported = pct
                onProgress?.invoke(pct)
            }
        }
    }

    companion object {
        private const val HEADER_SIZE = 0x40
        private const val TAG_BLOB = 0x626C6F62 // "blob" big-endian

        fun open(file: File): C3abBundle {
            val raf = RandomAccessFile(file, "r")
            try {
                val length = raf.length()
                if (length < HEADER_SIZE) throw IllegalArgumentException("assets.dat is too small")
                val header = ByteArray(HEADER_SIZE)
                raf.readFully(header)
                if (String(header, 0, 4, Charsets.US_ASCII) != "c3ab") {
                    throw IllegalArgumentException("Not a Construct 3 desktop asset bundle (bad magic)")
                }
                if (String(header, 16, 4, Charsets.US_ASCII) != "fdir") {
                    throw IllegalArgumentException("Unsupported Construct 3 bundle layout (missing fdir)")
                }
                val count = be32(header, 28)
                if (count !in 1..1_000_000) throw IllegalArgumentException("Unsupported bundle entry count: $count")

                raf.seek(HEADER_SIZE.toLong())
                val entries = ArrayList<Entry>(count)
                var cursor = 0L
                var blobSize = -1L
                var blobName: String? = null
                var i = 0
                while (i < count) {
                    raf.readInt() // record type
                    val nameLen = raf.readUnsignedByte()
                    val nameBytes = ByteArray(nameLen)
                    raf.readFully(nameBytes)
                    val name = String(nameBytes, Charsets.UTF_8)
                    val tag = raf.readInt()
                    if (tag == TAG_BLOB) {
                        if (i != count - 1) throw IllegalArgumentException("Unexpected blob record at $i of $count")
                        blobSize = raf.readLong()
                        blobName = name
                    } else {
                        raf.readInt() // hash (0)
                        val end = raf.readLong()
                        raf.readLong() // size of next file
                        raf.readLong() // size of next file (uncompressed)
                        if (end < cursor) throw IllegalArgumentException("Corrupt directory entry: $name")
                        entries.add(Entry(name, cursor, end - cursor))
                        cursor = end
                    }
                    i++
                }
                if (blobSize < 0 || blobName == null) throw IllegalArgumentException("Bundle has no blob record")
                val dataOffset = raf.filePointer
                val expected = dataOffset + blobSize
                if (expected != length) {
                    throw IllegalArgumentException("Bundle size mismatch (expected $expected, file is $length)")
                }
                entries.add(Entry(blobName, cursor, blobSize - cursor))
                return C3abBundle(raf, entries, dataOffset, blobSize)
            } catch (t: Throwable) {
                raf.close()
                throw t
            }
        }

        private fun be32(b: ByteArray, off: Int): Int =
            ((b[off].toInt() and 0xFF) shl 24) or ((b[off + 1].toInt() and 0xFF) shl 16) or
                ((b[off + 2].toInt() and 0xFF) shl 8) or (b[off + 3].toInt() and 0xFF)
    }
}
