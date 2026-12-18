package groot.mobile.data.media

import java.io.File

/**
 * Where media lives on the phone, all app-private and outside cloud backup (P7, P9):
 * decrypted originals and thumbnails for viewing, encrypted copies waiting to upload, and capture scratch space.
 */
class MediaFiles(root: File) {
    val media = File(root, "media").apply { mkdirs() }
    val thumbs = File(root, "thumbs").apply { mkdirs() }
    val outbox = File(root, "outbox").apply { mkdirs() }
    val capture = File(root, "capture").apply { mkdirs() }
    val download = File(root, "download").apply { mkdirs() }

    fun original(blobId: String) = File(media, blobId)
    fun thumb(blobId: String) = File(thumbs, blobId)
    fun outboxFile(blobId: String) = File(outbox, blobId)

    fun deleteBlob(blobId: String) {
        original(blobId).delete()
        thumb(blobId).delete()
        outboxFile(blobId).delete()
    }

    fun wipe() {
        listOf(media, thumbs, outbox, capture, download).forEach { d -> d.listFiles()?.forEach { it.deleteRecursively() } }
    }
}
