package groot.mobile.data.media

import android.app.ActivityManager
import android.content.Context
import android.graphics.BitmapFactory
import java.io.File

/** Packs a JPEG into a smaller file that gives back exactly the same bytes (spec/README.md, "Packed photos"). */
interface JpegCodec {
    /** Writes the packed form of [jpeg] to [out], already checked to unpack to the same bytes. False: keep the original. */
    fun pack(jpeg: File, out: File): Boolean

    /** Writes the original JPEG to [out]. */
    fun unpack(packed: File, out: File): Boolean
}

/** libjxl, built by native/jxl/build.sh. Returns 0 when it worked; the other codes are in native/jxl/mimmi_jxl.h. */
internal object JxlNative {
    val loaded: Boolean = runCatching { System.loadLibrary("mimmijxl") }.isSuccess

    external fun pack(from: String, to: String, maxPixels: Long, memoryLimit: Long): Int
    external fun unpack(from: String, to: String, memoryLimit: Long): Int
}

class JxlCodec(context: Context) : JpegCodec {
    private val activityManager = context.getSystemService(ActivityManager::class.java)

    // One at a time: packing takes hundreds of megabytes for a moment, and twenty photos can be picked at once.
    @Synchronized
    override fun pack(jpeg: File, out: File): Boolean {
        if (!JxlNative.loaded) return false
        val o = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(jpeg.path, o)
        val pixels = o.outWidth.toLong() * o.outHeight
        if (pixels <= 0 || pixels > Packing.MAX_PIXELS) return false
        val need = pixels * BYTES_PER_PIXEL + SPARE
        val memory = ActivityManager.MemoryInfo().also { activityManager.getMemoryInfo(it) }
        if (memory.lowMemory || memory.availMem - memory.threshold < need * 2) return false
        return JxlNative.pack(jpeg.path, out.path, Packing.MAX_PIXELS, need) == 0
    }

    @Synchronized
    override fun unpack(packed: File, out: File): Boolean = JxlNative.loaded && JxlNative.unpack(packed.path, out.path, UNPACK_LIMIT) == 0

    private companion object {
        /** Measured at 33 for a 16-megapixel photo. libjxl gives up cleanly if it would need more than this allows. */
        const val BYTES_PER_PIXEL = 40L
        const val SPARE = 32L shl 20
        const val UNPACK_LIMIT = 1L shl 30
    }
}
