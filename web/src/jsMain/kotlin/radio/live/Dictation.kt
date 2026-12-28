package radio.live

import kotlinx.browser.window
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.await
import kotlinx.coroutines.withTimeoutOrNull
import org.w3c.dom.mediacapture.MediaStreamTrack
import kotlin.js.Promise

private const val LANGUAGE = "ko-KR"
private const val FINAL_RESULT_WAIT_MS = 1_500L

/**
 * First-pass text from the browser's speech recognition. Every failure ends in "no text", never in an exception,
 * because the recording must go on without it.
 */
class Dictation private constructor(
    private val recognition: SpeechRecognition,
    private val track: MediaStreamTrack,
    private val onText: (String) -> Unit,
) {
    private var finished = ""
    private var session = ""
    private var stopping = false
    private var failed = false
    private val ended = CompletableDeferred<Unit>()

    private val text get() = listOf(finished, session).filter { it.isNotEmpty() }.joinToString(" ")

    private fun start() {
        recognition.lang = LANGUAGE
        recognition.continuous = true
        recognition.interimResults = true
        recognition.onresult = { event ->
            session = (0 until event.results.length as Int)
                .joinToString(" ") { (event.results[it][0].transcript as String).trim() }.trim()
            onText(text)
        }
        recognition.onerror = { event -> if (event.error != "no-speech") failed = true }
        recognition.onend = {
            finished = text
            session = ""
            // Browsers end recognition after a pause, while the speaker may still hold the floor.
            if (stopping || failed || !listen()) ended.complete(Unit)
        }
        if (!listen()) ended.complete(Unit)
    }

    private fun listen() = runCatching { recognition.start(track) }.isSuccess

    suspend fun stop(): String? {
        stopping = true
        runCatching { recognition.stop() }
        withTimeoutOrNull(FINAL_RESULT_WAIT_MS) { ended.await() }
        return text.ifEmpty { null }
    }

    companion object {
        private val constructor: dynamic =
            window.asDynamic().SpeechRecognition ?: window.asDynamic().webkitSpeechRecognition

        // On iOS, recognition and recording compete for one microphone and the recording can turn silent.
        // Not yet checked on a device, so the recording wins and the server makes the text.
        private val isIos = window.navigator.let {
            Regex("iPhone|iPad|iPod").containsMatchIn(it.userAgent) ||
                ("Macintosh" in it.userAgent && it.maxTouchPoints > 1)
        }

        private var onDevice = false

        /** Call once before talking: finds out whether speech can stay on this device. */
        suspend fun prepare() {
            if (constructor == null || constructor.available == null) return
            onDevice = runCatching {
                val options = jso { langs = arrayOf(LANGUAGE); processLocally = true }
                constructor.available(options).unsafeCast<Promise<String>>().await() == "available"
            }.getOrDefault(false)
        }

        fun start(track: MediaStreamTrack, onText: (String) -> Unit): Dictation? {
            if (constructor == null || isIos) return null
            val constructor = constructor
            val recognition = js("new constructor()").unsafeCast<SpeechRecognition>()
            if (onDevice) recognition.processLocally = true
            return Dictation(recognition, track, onText).also { it.start() }
        }
    }
}
