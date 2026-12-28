package radio

import java.util.concurrent.CountDownLatch
import java.util.concurrent.atomic.AtomicInteger
import kotlin.concurrent.thread
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import radio.live.Member
import radio.live.Room

class RoomTest {
    private fun member(id: String) = Member(Peer(id, id.hashCode().toLong(), id))
    private fun Member.received() = generateSequence { outbox.tryReceive().getOrNull() }.toList()

    @Test
    fun `only one of many simultaneous requests gets the floor`() {
        val room = Room()
        val members = List(ROOM_CAPACITY) { member("m$it") }.onEach { room.join(it) }
        val start = CountDownLatch(1)
        val granted = AtomicInteger()
        members.map { thread { start.await(); if (room.requestFloor(it.peer.id)) granted.incrementAndGet() } }
            .also { start.countDown() }
            .forEach { it.join() }
        assertEquals(1, granted.get())
    }

    @Test
    fun `leaving frees the floor and only the holder can release it`() {
        val room = Room()
        val a = member("a").also { room.join(it) }
        val b = member("b").also { room.join(it) }
        assertTrue(room.requestFloor("a"))
        room.releaseFloor("b")
        assertFalse(room.requestFloor("b"))
        b.received()
        room.leave("a")
        assertEquals(listOf(ServerMessage.Floor(null), ServerMessage.PeerLeft("a")), b.received())
        assertTrue(room.requestFloor("b"))
        assertEquals(0, a.received().count { it == ServerMessage.PeerLeft("b") })
    }

    @Test
    fun `a full room refuses the next connection`() {
        val room = Room()
        repeat(ROOM_CAPACITY) { assertTrue(room.join(member("m$it"))) }
        assertFalse(room.join(member("late")))
        room.leave("m0")
        assertTrue(room.join(member("late")))
    }

    @Test
    fun `a connection that stops reading is dropped`() {
        val room = Room()
        val slow = member("slow").also { room.join(it) }
        repeat(300) { room.broadcast(ServerMessage.Floor(null)) }
        assertTrue(slow.outbox.trySend(ServerMessage.FloorDenied).isClosed)
    }
}
