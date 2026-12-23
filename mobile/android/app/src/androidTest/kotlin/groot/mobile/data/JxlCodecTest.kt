package groot.mobile.data

import android.graphics.BitmapFactory
import android.util.Log
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import groot.mobile.data.media.JxlCodec
import groot.mobile.data.media.MediaFiles
import groot.mobile.data.media.Packing
import groot.mobile.data.model.Packed
import org.json.JSONObject
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File

/** The real library against spec/vectors/packed. Needs a phone or emulator: `./gradlew :app:connectedDebugAndroidTest`. */
@RunWith(AndroidJUnit4::class)
class JxlCodecTest {
    private val inst = InstrumentationRegistry.getInstrumentation()
    private val dir = File(inst.targetContext.cacheDir, "jxl-test").apply { deleteRecursively(); mkdirs() }
    private val codec = JxlCodec(inst.targetContext)
    private val packing = Packing(MediaFiles(dir), codec)
    private lateinit var vectors: JSONObject

    private fun asset(name: String) = File(dir, name).apply { inst.context.assets.open(name).use { i -> outputStream().use { i.copyTo(it) } } }

    @Before
    fun load() {
        vectors = JSONObject(asset("packed.json").readText())
    }

    @Test
    fun vectorsUnpackToTheSameBytesAndPackAgain() {
        val files = vectors.getJSONArray("files")
        for (i in 0 until files.length()) {
            val v = files.getJSONObject(i)
            val name = v.getString("name")
            val jpeg = asset("$name.jpg")
            val out = File(dir, "out.jpg")
            packing.unpack(Packed.fromJson(v.getJSONObject("packed")), asset("$name.jxl"), out)
            assertArrayEquals(name, jpeg.readBytes(), out.readBytes())
            val again = packing.pack(jpeg)
            assertNotNull(name, again)
            packing.unpack(again!!.packed, again.file, out)
            assertArrayEquals(name, jpeg.readBytes(), out.readBytes())
        }
    }

    @Test
    fun badFilesAreRefused() {
        val reject = vectors.getJSONArray("reject")
        for (i in 0 until reject.length()) assertFalse(codec.unpack(asset(reject.getString(i)), File(dir, "bad.jpg")))
        val cut = File(dir, "cut.jpg").apply { writeBytes(asset("exif.jpg").readBytes().copyOf(300)) }
        assertFalse(codec.pack(cut, File(dir, "cut.jxl")))
    }

    /** Optional: `adb push photo.jpg /data/local/tmp/mimmi.jpg` first. Logs time and size under "JxlCodecTest". */
    @Test
    fun aPhotoFromTheDevice() {
        val src = File("/data/local/tmp/mimmi.jpg")
        assumeTrue(src.canRead())
        val photo = File(dir, "photo.jpg").also { src.copyTo(it, overwrite = true) }
        val t0 = System.nanoTime()
        val r = packing.pack(photo)
        val t1 = System.nanoTime()
        assertNotNull("not packed (too large, or not enough free memory)", r)
        val out = File(dir, "photo-out.jpg")
        packing.unpack(r!!.packed, r.file, out)
        val t2 = System.nanoTime()
        assertEquals(Packing.sha256(photo), Packing.sha256(out))
        assertTrue(BitmapFactory.decodeFile(out.path, BitmapFactory.Options().apply { inSampleSize = 8 }) != null)
        Log.i("JxlCodecTest", "${photo.length()} -> ${r.file.length()} bytes, pack ${(t1 - t0) / 1_000_000} ms, unpack ${(t2 - t1) / 1_000_000} ms")
    }
}
