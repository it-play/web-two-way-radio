package radio

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/** WebSocket close code when the channel already has [ROOM_CAPACITY] connections. */
const val CLOSE_ROOM_FULL = 4001

val wsJson = Json { ignoreUnknownKeys = true }

/** One browser connection in a channel. The same user can have several. */
@Serializable
data class Peer(val id: String, val userId: Long, val name: String)

@Serializable
sealed interface ClientMessage {
    @Serializable
    data object FloorRequest : ClientMessage

    @Serializable
    data object FloorRelease : ClientMessage

    /** WebRTC offer, answer or ICE candidate for one peer. The server forwards [data] unread. */
    @Serializable
    data class Signal(val to: String, val data: String) : ClientMessage

    /** Final first-pass text, sent before the recording is uploaded. */
    @Serializable
    data class ClipText(val clipId: String, val startedAt: Long, val durationMs: Long, val text: String) : ClientMessage
}

@Serializable
sealed interface ServerMessage {
    @Serializable
    data class Welcome(val selfId: String, val peers: List<Peer>, val holderId: String?) : ServerMessage

    @Serializable
    data class PeerJoined(val peer: Peer) : ServerMessage

    @Serializable
    data class PeerLeft(val peerId: String) : ServerMessage

    /** Who may talk now. Null means the floor is free. */
    @Serializable
    data class Floor(val holderId: String?) : ServerMessage

    @Serializable
    data object FloorDenied : ServerMessage

    @Serializable
    data class Signal(val from: String, val data: String) : ServerMessage

    /** A clip was announced, uploaded or corrected. */
    @Serializable
    data class Clip(val clip: ClipDto) : ServerMessage
}
