package radio.live

import io.vaxcer.web.annotation.Controller
import io.vaxcer.web.annotation.CookieValue
import io.vaxcer.web.annotation.GetMapping
import io.vaxcer.web.annotation.PathVariable
import io.vaxcer.web.annotation.PostMapping
import io.vaxcer.web.http.HttpResponse
import io.vaxcer.web.websocket.WebSocketMessage
import io.vaxcer.web.websocket.WebSocketSession
import java.io.IOException
import java.util.UUID
import kotlinx.coroutines.Job
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.serialization.SerializationException
import radio.CLOSE_ROOM_FULL
import radio.ClientMessage
import radio.ClipDto
import radio.ClipStatus
import radio.MAX_TALK_MS
import radio.Peer
import radio.ServerMessage
import radio.TicketDto
import radio.auth.SESSION_COOKIE
import radio.auth.SessionUser
import radio.auth.Tickets
import radio.auth.currentUser
import radio.channel.Channels
import radio.clip.cleanDuration
import radio.clip.cleanStartedAt
import radio.clip.cleanText
import radio.wsJson

private const val CLOSE_BAD_MESSAGE = 1003

@Controller
class LiveController(private val rooms: Rooms, private val channels: Channels, private val tickets: Tickets) {
    @PostMapping("/channels/{id}/ticket")
    suspend fun ticket(@PathVariable id: Long, @CookieValue(SESSION_COOKIE) session: String): TicketDto {
        channels.requireMember(id, currentUser().id)
        return TicketDto(tickets.issue(session))
    }

    @GetMapping("/ws/channels/{id}")
    suspend fun connect(@PathVariable id: Long): HttpResponse {
        val user = currentUser()
        channels.requireMember(id, user.id)
        return HttpResponse.webSocket { session -> serve(session, rooms[id], id, user) }
    }
}

internal suspend fun serve(session: WebSocketSession, room: Room, channelId: Long, user: SessionUser) {
    val member = Member(Peer(UUID.randomUUID().toString(), user.id, user.name))
    val id = member.peer.id
    if (!room.join(member)) return session.close(CLOSE_ROOM_FULL, "Room is full")
    try {
        coroutineScope {
            val sender = launch { sendAll(session, member) }
            var talkLimit: Job? = null
            for (frame in session.incoming) {
                val message = try {
                    wsJson.decodeFromString(ClientMessage.serializer(), (frame as? WebSocketMessage.Text)?.text ?: continue)
                } catch (_: SerializationException) {
                    session.close(CLOSE_BAD_MESSAGE, "Unknown message")
                    break
                }
                when (message) {
                    ClientMessage.FloorRequest -> if (room.requestFloor(id)) {
                        talkLimit?.cancel()
                        talkLimit = launch {
                            delay(MAX_TALK_MS)
                            room.releaseFloor(id)
                        }
                    }
                    ClientMessage.FloorRelease -> {
                        talkLimit?.cancel()
                        room.releaseFloor(id)
                    }
                    is ClientMessage.Signal -> room.signal(id, message.to, message.data)
                    is ClientMessage.ClipText -> room.broadcast(ServerMessage.Clip(message.toClip(member.peer, channelId)))
                }
            }
            talkLimit?.cancel()
            sender.cancel()
        }
    } finally {
        room.leave(id)
    }
}

private suspend fun sendAll(session: WebSocketSession, member: Member) {
    try {
        for (message in member.outbox) session.send(wsJson.encodeToString(ServerMessage.serializer(), message))
        session.close(1000, "")
    } catch (_: IOException) {
        // The client is gone. The receiving side sees that too and cleans up.
    }
}

private fun ClientMessage.ClipText.toClip(peer: Peer, channelId: Long) = ClipDto(
    id = clipId,
    channelId = channelId,
    userId = peer.userId,
    userName = peer.name,
    startedAt = cleanStartedAt(startedAt),
    durationMs = cleanDuration(durationMs),
    textV1 = cleanText(text),
    textV2 = null,
    summary = null,
    status = ClipStatus.PENDING,
)
