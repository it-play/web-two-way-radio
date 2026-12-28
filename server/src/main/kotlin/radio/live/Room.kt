package radio.live

import io.vaxcer.core.Component
import java.util.concurrent.ConcurrentHashMap
import kotlinx.coroutines.channels.Channel
import radio.Peer
import radio.ROOM_CAPACITY
import radio.ServerMessage

/** [outbox] keeps a slow connection from blocking the room. A connection that falls this far behind is dropped. */
class Member(val peer: Peer, val outbox: Channel<ServerMessage> = Channel(256)) {
    fun send(message: ServerMessage) {
        if (outbox.trySend(message).isFailure) outbox.close()
    }
}

/**
 * Who is connected to one channel and who may talk. State lives in this process only,
 * so the application must run as a single instance.
 */
class Room {
    private val members = LinkedHashMap<String, Member>()
    private var holderId: String? = null

    /** Returns false when the room is full. */
    @Synchronized
    fun join(member: Member): Boolean {
        if (members.size >= ROOM_CAPACITY) return false
        member.send(ServerMessage.Welcome(member.peer.id, members.values.map { it.peer }, holderId))
        broadcast(ServerMessage.PeerJoined(member.peer))
        members[member.peer.id] = member
        return true
    }

    @Synchronized
    fun leave(id: String) {
        if (members.remove(id) == null) return
        releaseFloor(id)
        broadcast(ServerMessage.PeerLeft(id))
    }

    /** Returns true only for the one connection that gets the floor. */
    @Synchronized
    fun requestFloor(id: String): Boolean {
        if (holderId != null || id !in members) {
            members[id]?.send(ServerMessage.FloorDenied)
            return false
        }
        holderId = id
        broadcast(ServerMessage.Floor(id))
        return true
    }

    /** Does nothing unless [id] holds the floor. */
    @Synchronized
    fun releaseFloor(id: String) {
        if (holderId != id) return
        holderId = null
        broadcast(ServerMessage.Floor(null))
    }

    @Synchronized
    fun signal(from: String, to: String, data: String) {
        members[to]?.send(ServerMessage.Signal(from, data))
    }

    @Synchronized
    fun broadcast(message: ServerMessage) = members.values.forEach { it.send(message) }

    @Synchronized
    fun userIds(): Set<Long> = members.values.mapTo(HashSet()) { it.peer.userId }

    @Synchronized
    fun disconnect(users: (Long) -> Boolean) =
        members.values.filter { users(it.peer.userId) }.forEach { it.outbox.close() }
}

@Component
class Rooms {
    private val rooms = ConcurrentHashMap<Long, Room>()

    operator fun get(channelId: Long): Room = rooms.computeIfAbsent(channelId) { Room() }

    fun disconnect(match: (userId: Long, channelId: Long) -> Boolean) =
        rooms.forEach { (channelId, room) -> room.disconnect { match(it, channelId) } }
}
