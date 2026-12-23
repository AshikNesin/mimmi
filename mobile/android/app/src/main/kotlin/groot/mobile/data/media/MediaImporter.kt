package groot.mobile.data.media

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Matrix
import android.media.ExifInterface
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.provider.OpenableColumns
import groot.mobile.data.crypto.BlobCipher
import groot.mobile.data.model.Attachment
import groot.mobile.data.model.MediaKind
import groot.mobile.data.model.newId
import java.io.File
import java.util.Base64

/**
 * Turns a captured or picked file into an [Attachment]: copies it into app-private storage, reads its size and
 * duration, makes the thumbnail (and a JPEG display copy for HEIC), gives each file its own key, and packs JPEGs.
 * Thumbnails are made here because the server cannot (DESIGN.md §4.3).
 */
class MediaImporter(private val context: Context, private val files: MediaFiles, private val packing: Packing) {
    private val b64 = Base64.getEncoder()

    /** [files] is what to encrypt and upload for each blob id; [temporary] ones are deleted after that. */
    data class Imported(val attachment: Attachment, val files: List<Pair<String, File>>, val thumbIds: Set<String>, val temporary: List<File>)

    fun fromUri(uri: Uri, kind: MediaKind): Imported {
        val cr = context.contentResolver
        val mime = cr.getType(uri) ?: guessMime(kind, uri.lastPathSegment.orEmpty())
        val name = cr.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
            if (c.moveToFirst()) c.getString(0) else null
        } ?: uri.lastPathSegment ?: "file"
        val blob = newId()
        val dest = files.original(blob)
        cr.openInputStream(uri)?.use { i -> dest.outputStream().use { o -> i.copyTo(o) } } ?: error("cannot read $uri")
        return fromFile(dest, blob, kind, mime, name)
    }

    /** [file] is already at `files.original(blob)` or is moved there. */
    fun fromFile(file: File, blob: String, kind: MediaKind, mime: String, name: String): Imported {
        val dest = files.original(blob)
        if (file != dest && !file.renameTo(dest)) {
            file.copyTo(dest, overwrite = true)
            file.delete()
        }
        val key = BlobCipher.newKey()
        val out = mutableListOf(blob to dest)
        var thumbId: String? = null
        var thumbKey: ByteArray? = null
        var displayId: String? = null
        var displayKey: ByteArray? = null
        var width = 0
        var height = 0
        var duration = 0L
        when (kind) {
            MediaKind.Photo -> {
                val (w, h, rot) = imageSize(dest)
                width = w
                height = h
                decodeSampled(dest, THUMB_PX, rot)?.let { bmp ->
                    thumbId = newId()
                    writeJpeg(bmp, files.thumb(thumbId!!), 82)
                    bmp.recycle()
                    thumbKey = BlobCipher.newKey()
                    out += thumbId!! to files.thumb(thumbId!!)
                }
                if (mime.contains("heic") || mime.contains("heif") || name.lowercase().endsWith(".heic")) {
                    decodeSampled(dest, DISPLAY_PX, rot)?.let { bmp ->
                        displayId = newId()
                        writeJpeg(bmp, files.original(displayId!!), 80)
                        bmp.recycle()
                        displayKey = BlobCipher.newKey()
                        out += displayId!! to files.original(displayId!!)
                    }
                }
            }
            MediaKind.Video, MediaKind.Voice -> {
                val r = MediaMetadataRetriever()
                try {
                    r.setDataSource(dest.absolutePath)
                    duration = r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull() ?: 0
                    if (kind == MediaKind.Video) {
                        val rot = r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_ROTATION)?.toIntOrNull() ?: 0
                        val vw = r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_WIDTH)?.toIntOrNull() ?: 0
                        val vh = r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_HEIGHT)?.toIntOrNull() ?: 0
                        if (rot == 90 || rot == 270) { width = vh; height = vw } else { width = vw; height = vh }
                        r.getFrameAtTime(0)?.let { frame ->
                            val scaled = scaleDown(frame, THUMB_PX)
                            thumbId = newId()
                            writeJpeg(scaled, files.thumb(thumbId!!), 82)
                            thumbKey = BlobCipher.newKey()
                            out += thumbId!! to files.thumb(thumbId!!)
                        }
                    }
                } catch (_: RuntimeException) {
                    // An unreadable file still attaches; it just has no poster or duration.
                } finally {
                    r.release()
                }
            }
        }
        // The phone keeps the plain JPEG for viewing; only what is uploaded is packed.
        val packed = if (kind == MediaKind.Photo) packing.pack(dest) else null
        val displayPacked = displayId?.let { packing.pack(files.original(it)) }
        val att = Attachment(
            blob = blob,
            thumb = thumbId,
            display = displayId,
            kind = kind,
            mime = mime,
            name = name,
            bytes = dest.length(),
            durationMs = duration,
            width = width,
            height = height,
            key = b64.encodeToString(key),
            thumbKey = thumbKey?.let(b64::encodeToString),
            displayKey = displayKey?.let(b64::encodeToString),
            packed = packed?.packed,
            displayPacked = displayPacked?.packed,
        )
        val upload = out.map { (id, f) ->
            id to when (id) {
                blob -> packed?.file ?: f
                displayId -> displayPacked?.file ?: f
                else -> f
            }
        }
        return Imported(att, upload, setOfNotNull(thumbId), listOfNotNull(packed?.file, displayPacked?.file))
    }

    private fun imageSize(f: File): Triple<Int, Int, Int> {
        val o = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(f.absolutePath, o)
        val rot = runCatching {
            when (ExifInterface(f.absolutePath).getAttributeInt(ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_NORMAL)) {
                ExifInterface.ORIENTATION_ROTATE_90 -> 90
                ExifInterface.ORIENTATION_ROTATE_180 -> 180
                ExifInterface.ORIENTATION_ROTATE_270 -> 270
                else -> 0
            }
        }.getOrDefault(0)
        return if (rot == 90 || rot == 270) Triple(o.outHeight, o.outWidth, rot) else Triple(o.outWidth, o.outHeight, rot)
    }

    companion object {
        const val THUMB_PX = 512
        const val DISPLAY_PX = 2048

        fun guessMime(kind: MediaKind, name: String): String = when {
            name.endsWith(".png", true) -> "image/png"
            name.endsWith(".heic", true) -> "image/heic"
            name.endsWith(".mp4", true) -> "video/mp4"
            name.endsWith(".m4a", true) -> "audio/mp4"
            kind == MediaKind.Photo -> "image/jpeg"
            kind == MediaKind.Video -> "video/mp4"
            else -> "audio/mp4"
        }

        /** Decodes at a power-of-two sample size, then scales and rotates so the longest side is at most [max]. */
        fun decodeSampled(f: File, max: Int, rotation: Int = 0): Bitmap? {
            val o = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeFile(f.absolutePath, o)
            if (o.outWidth <= 0) return null
            var sample = 1
            while (maxOf(o.outWidth, o.outHeight) / (sample * 2) >= max) sample *= 2
            val bmp = BitmapFactory.decodeFile(f.absolutePath, BitmapFactory.Options().apply { inSampleSize = sample }) ?: return null
            val scaled = scaleDown(bmp, max)
            if (rotation == 0) return scaled
            val m = Matrix().apply { postRotate(rotation.toFloat()) }
            return Bitmap.createBitmap(scaled, 0, 0, scaled.width, scaled.height, m, true).also { if (it !== scaled) scaled.recycle() }
        }

        fun scaleDown(bmp: Bitmap, max: Int): Bitmap {
            val longest = maxOf(bmp.width, bmp.height)
            if (longest <= max) return bmp
            val s = max.toFloat() / longest
            return Bitmap.createScaledBitmap(bmp, (bmp.width * s).toInt().coerceAtLeast(1), (bmp.height * s).toInt().coerceAtLeast(1), true)
                .also { if (it !== bmp) bmp.recycle() }
        }

        fun writeJpeg(bmp: Bitmap, f: File, quality: Int) {
            f.outputStream().use { bmp.compress(Bitmap.CompressFormat.JPEG, quality, it) }
        }
    }
}
