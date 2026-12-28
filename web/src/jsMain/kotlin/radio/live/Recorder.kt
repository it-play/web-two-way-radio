package radio.live

import kotlinx.browser.window
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.await
import org.w3c.dom.mediacapture.MediaStream
import org.w3c.dom.mediacapture.MediaStreamTrack
import org.w3c.files.Blob
import kotlin.js.Promise

private val TYPES = listOf("audio/webm;codecs=opus", "audio/mp4")

/** Records the microphone from [open] until [stop]. */
class Recorder private constructor(private val stream: MediaStream) {
    private val recorder = MediaRecorder(
        stream,
        jso {
            TYPES.firstOrNull { MediaRecorder.isTypeSupported(it) }?.let { mimeType = it }
            audioBitsPerSecond = 32_000
        },
    )
    private val parts = mutableListOf<Blob>()
    private val stopped = CompletableDeferred<Unit>()

    val track: MediaStreamTrack get() = stream.getAudioTracks().first()

    init {
        recorder.ondataavailable = { event -> parts += event.data.unsafeCast<Blob>() }
        // Also fires on its own when the microphone is unplugged or taken away.
        recorder.onstop = { stopped.complete(Unit) }
    }

    fun start() = recorder.start()

    suspend fun stop(): Blob {
        if (!stopped.isCompleted) recorder.stop()
        stopped.await()
        release()
        return blobOf(parts.toTypedArray(), recorder.mimeType)
    }

    /** Turns the microphone off without keeping a recording. */
    fun release() = stream.getTracks().forEach { it.stop() }

    companion object {
        suspend fun open(): Recorder {
            val audio = jso { echoCancellation = true; noiseSuppression = true; autoGainControl = true }
            val request = window.navigator.asDynamic().mediaDevices.getUserMedia(jso { this.audio = audio })
            return Recorder(request.unsafeCast<Promise<MediaStream>>().await())
        }
    }
}
