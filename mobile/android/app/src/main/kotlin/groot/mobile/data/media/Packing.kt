package groot.mobile.data.media

import groot.mobile.data.model.Packed
import java.io.File
import java.io.IOException
import java.security.MessageDigest

/** When a photo is stored packed, and the way back (spec/README.md, "Packed photos"; the same rules as web/src/data/packing.ts). */
class Packing(private val files: MediaFiles, private val codec: JpegCodec) {
    class Result(val packed: Packed, val file: File)

    /** The packed form of [photo] to upload in its place, or null to store the file as it is. The caller deletes the file. */
    fun pack(photo: File): Result? {
        val size = photo.length()
        if (size > MAX_BYTES || !isJpeg(photo)) return null
        val out = File.createTempFile("pack", ".jxl", files.download)
        val ok = runCatching { codec.pack(photo, out) && out.length() in 1..(size * MAX_RATIO).toLong() }.getOrDefault(false)
        if (!ok) {
            out.delete()
            return null
        }
        return Result(Packed(Packed.JXL_JPEG, out.length(), sha256(photo)), out)
    }

    /** Turns a decrypted packed file into the original at [out], or throws: nothing but the exact original is ever written there. */
    fun unpack(packed: Packed, from: File, out: File) {
        if (packed.codec != Packed.JXL_JPEG) throw IOException("unknown packing ${packed.codec}")
        val tmp = File.createTempFile("unpack", ".jpg", files.download)
        try {
            if (!codec.unpack(from, tmp)) throw IOException("cannot unpack")
            if (sha256(tmp) != packed.sha256) throw IOException("unpacked file differs from the original")
            if (!tmp.renameTo(out)) throw IOException("rename failed")
        } finally {
            tmp.delete()
        }
    }

    private fun isJpeg(f: File): Boolean = f.inputStream().use { it.read() == 0xFF && it.read() == 0xD8 && it.read() == 0xFF }

    companion object {
        const val MAX_PIXELS = 24_000_000L
        const val MAX_BYTES = 64L shl 20
        const val MAX_RATIO = 0.95

        fun sha256(f: File): String {
            val d = MessageDigest.getInstance("SHA-256")
            f.inputStream().use { i ->
                val buf = ByteArray(1 shl 16)
                while (true) {
                    val n = i.read(buf)
                    if (n < 0) break
                    d.update(buf, 0, n)
                }
            }
            return d.digest().joinToString("") { "%02x".format(it) }
        }
    }
}
