package groot.mobile.feature.share

import android.content.Intent
import android.net.Uri
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class SharedContentTest {
    private val photo = Uri.parse("content://media/external/images/media/1")
    private val video = Uri.parse("content://media/external/video/media/2")

    @Test
    fun onePhoto() {
        val i = Intent(Intent.ACTION_SEND).setType("image/jpeg").putExtra(Intent.EXTRA_STREAM, photo)
        assertEquals(SharedContent(listOf(photo), null), SharedContent.from(i))
    }

    @Test
    fun severalPhotosAndVideos() {
        val i = Intent(Intent.ACTION_SEND_MULTIPLE).setType("*/*")
            .putParcelableArrayListExtra(Intent.EXTRA_STREAM, arrayListOf(photo, video))
        assertEquals(listOf(photo, video), SharedContent.from(i)?.media)
    }

    @Test
    fun capsTheCount() {
        val many = ArrayList((1..30).map { Uri.parse("content://media/external/images/media/$it") })
        val i = Intent(Intent.ACTION_SEND_MULTIPLE).setType("image/*").putParcelableArrayListExtra(Intent.EXTRA_STREAM, many)
        assertEquals(SharedContent.MAX_MEDIA, SharedContent.from(i)?.media?.size)
    }

    @Test
    fun text() {
        val i = Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, "  A good day  ")
        assertEquals(SharedContent(emptyList(), "A good day"), SharedContent.from(i))
    }

    @Test
    fun notAShareOrEmpty() {
        assertNull(SharedContent.from(null))
        assertNull(SharedContent.from(Intent(Intent.ACTION_MAIN)))
        assertNull(SharedContent.from(Intent(Intent.ACTION_SEND).setType("image/jpeg")))
    }
}
