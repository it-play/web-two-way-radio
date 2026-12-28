package radio.live

import kotlinx.browser.document
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.await
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import org.w3c.dom.HTMLAudioElement
import org.w3c.dom.mediacapture.MediaStream
import org.w3c.dom.mediacapture.MediaStreamTrack

private const val STUN_URL = "stun:stun.l.google.com:19302"

/**
 * Direct connections to every other member of the channel. There is no relay: when a direct connection
 * is impossible, the listener hears the uploaded recording instead.
 */
class Mesh(
    private val scope: CoroutineScope,
    private val signal: (to: String, data: String) -> Unit,
    private val onCaption: (from: String, text: String) -> Unit,
    private val onChange: () -> Unit,
) {
    private class Link(val connection: RTCPeerConnection) {
        val captions = connection.createDataChannel("captions", jso { negotiated = true; id = 0 })
        val audio = (document.createElement("audio") as HTMLAudioElement).apply { autoplay = true; muted = true }
        var sender: RTCRtpSender? = null

        // Signals must be applied in the order they arrived, and each one takes several async steps.
        val order = Mutex()
    }

    private val links = mutableMapOf<String, Link>()
    private var track: MediaStreamTrack? = null
    private var speakerId: String? = null

    fun isConnected(peerId: String) = links[peerId]?.connection?.connectionState == "connected"

    /** The member who just joined calls everyone already there, so two members never call each other at once. */
    fun call(peerId: String) {
        val link = open(peerId)
        link.sender = link.connection.addTransceiver("audio", jso { direction = "sendrecv" }).sender
        enqueue(link) {
            link.sender?.replaceTrack(track)?.await()
            describe(peerId, link)
        }
    }

    fun receive(from: String, data: String) {
        val message = JSON.parse<dynamic>(data)
        val link = links[from] ?: open(from)
        enqueue(link) {
            if (message.candidate != null) {
                link.connection.addIceCandidate(message.candidate).await()
                return@enqueue
            }
            link.connection.setRemoteDescription(message.description).await()
            if (message.description.type == "offer") {
                val transceiver = link.connection.getTransceivers().first()
                transceiver.direction = "sendrecv"
                link.sender = transceiver.sender
                transceiver.sender.replaceTrack(track).await()
                describe(from, link)
            }
        }
    }

    fun drop(peerId: String) {
        links.remove(peerId)?.close()
        onChange()
    }

    /** Sends [track] to everyone, or silence when null. */
    fun talk(track: MediaStreamTrack?) {
        this.track = track
        links.values.forEach { link -> enqueue(link) { link.sender?.replaceTrack(track)?.await() } }
    }

    /** Plays only the member the server gave the floor to, whatever the others send. */
    fun listenTo(peerId: String?) {
        speakerId = peerId
        links.forEach { (id, link) -> link.audio.muted = id != peerId }
    }

    fun caption(text: String) = links.values.forEach { if (it.captions.readyState == "open") it.captions.send(text) }

    fun close() {
        links.values.forEach { it.close() }
        links.clear()
    }

    private fun open(peerId: String): Link {
        val connection = RTCPeerConnection(jso { iceServers = arrayOf(jso { urls = STUN_URL }) })
        val link = Link(connection)
        links[peerId] = link
        link.audio.muted = peerId != speakerId
        link.captions.onmessage = { event -> onCaption(peerId, event.data as String) }
        connection.ontrack = { event ->
            link.audio.srcObject = MediaStream(arrayOf(event.track.unsafeCast<MediaStreamTrack>()))
        }
        connection.onicecandidate = { event ->
            if (event.candidate != null) signal(peerId, JSON.stringify(jso { candidate = event.candidate }))
        }
        connection.onconnectionstatechange = { onChange() }
        return link
    }

    private suspend fun describe(peerId: String, link: Link) {
        link.connection.setLocalDescription().await()
        signal(peerId, JSON.stringify(jso { description = link.connection.localDescription }))
    }

    private fun enqueue(link: Link, block: suspend () -> Unit) {
        scope.launch {
            link.order.withLock {
                // A failed connection is not fatal: this member gets the recording from the server.
                runCatching { block() }.onFailure { console.warn("Peer connection step failed", it) }
            }
        }
    }

    private fun Link.close() {
        connection.close()
        audio.srcObject = null
    }
}
