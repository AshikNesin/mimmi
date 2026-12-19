package groot.mobile.feature.share

import android.content.Intent
import android.net.Uri
import androidx.core.content.IntentCompat

/** What another app shared into Mimmi (its share sheet): photos and videos, and text. Becomes a new entry. */
data class SharedContent(val media: List<Uri>, val text: String?) {
    companion object {
        /** Most an entry takes in one share, as the photo picker. */
        const val MAX_MEDIA = 20

        /** The share in [intent], or null when it isn't a share or carries nothing Mimmi keeps. */
        fun from(intent: Intent?): SharedContent? {
            if (intent == null) return null
            val media = when (intent.action) {
                Intent.ACTION_SEND -> listOfNotNull(IntentCompat.getParcelableExtra(intent, Intent.EXTRA_STREAM, Uri::class.java))
                Intent.ACTION_SEND_MULTIPLE -> IntentCompat.getParcelableArrayListExtra(intent, Intent.EXTRA_STREAM, Uri::class.java).orEmpty()
                else -> return null
            }.take(MAX_MEDIA)
            val text = intent.getStringExtra(Intent.EXTRA_TEXT)?.trim()?.takeIf { it.isNotEmpty() }
            return if (media.isEmpty() && text == null) null else SharedContent(media, text)
        }
    }
}
