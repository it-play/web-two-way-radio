package radio.ui

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import kotlinx.browser.document
import org.w3c.dom.HTMLAudioElement
import radio.Api

/** Plays one recording at a time. Recordings that were missed live wait in line. */
class Player {
    var clipId by mutableStateOf<String?>(null)
        private set

    /** Seconds from the start. The duration comes from the clip, because recorded files often lack it. */
    var position by mutableStateOf(0.0)
        private set

    private val waiting = ArrayDeque<String>()
    private val audio = (document.createElement("audio") as HTMLAudioElement).apply {
        ontimeupdate = { position = currentTime; null }
        onended = { next(); null }
        onerror = { _, _, _, _, _ -> next(); null }
    }

    fun toggle(id: String) {
        if (clipId == id) stop() else play(id)
    }

    fun enqueue(id: String) {
        if (clipId == null) play(id) else waiting += id
    }

    fun seek(seconds: Double) {
        audio.currentTime = seconds
        position = seconds
    }

    fun stop() {
        waiting.clear()
        audio.pause()
        clipId = null
    }

    private fun play(id: String) {
        clipId = id
        position = 0.0
        audio.src = Api.audioUrl(id)
        // Refused when the user has not touched the page yet. The clip stays in the list to play by hand.
        audio.asDynamic().play().catch { _: dynamic -> if (clipId == id) next() }
    }

    private fun next() {
        clipId = null
        waiting.removeFirstOrNull()?.let(::play)
    }
}
