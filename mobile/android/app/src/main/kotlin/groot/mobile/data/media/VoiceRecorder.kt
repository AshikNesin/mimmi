package groot.mobile.data.media

import android.content.Context
import android.media.MediaRecorder
import android.os.Build
import java.io.File

/** In-app voice notes: AAC in .m4a, mono, 64 kbps (DESIGN.md §7). Foreground only, no service. */
class VoiceRecorder(private val context: Context) {
    private var recorder: MediaRecorder? = null
    var file: File? = null
        private set

    fun start(into: File) {
        stop()
        file = into
        val r = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) MediaRecorder(context) else @Suppress("DEPRECATION") MediaRecorder()
        recorder = r.apply {
            setAudioSource(MediaRecorder.AudioSource.MIC)
            setOutputFormat(MediaRecorder.OutputFormat.MPEG_4)
            setAudioEncoder(MediaRecorder.AudioEncoder.AAC)
            setAudioChannels(1)
            setAudioSamplingRate(44_100)
            setAudioEncodingBitRate(64_000)
            setOutputFile(into.absolutePath)
            prepare()
            start()
        }
    }

    /** 0..1 loudness since the last call, for the waveform. */
    fun level(): Float = (recorder?.maxAmplitude ?: 0) / 32767f

    /** Stops and returns the recording, or null if nothing usable was recorded. */
    fun stop(): File? {
        val r = recorder ?: return null
        recorder = null
        val ok = runCatching { r.stop() }.isSuccess
        r.release()
        return if (ok) file else file?.also { it.delete() }.let { null }
    }

    fun discard() {
        stop()?.delete()
        file = null
    }
}
