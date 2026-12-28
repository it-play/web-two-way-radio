package radio

import io.vaxcer.web.http.HttpRequest
import io.vaxcer.web.websocket.WebSocketMessage
import io.vaxcer.web.websocket.WebSocketSession
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import radio.auth.SessionUser
import radio.live.Room
import radio.live.serve

@OptIn(ExperimentalCoroutinesApi::class)
class TalkLimitTest {
    private class FakeSession : WebSocketSession {
        override val incoming = Channel<WebSocketMessage>(Channel.UNLIMITED)
        val sent = mutableListOf<ServerMessage>()
        override val request: HttpRequest get() = error("unused")
        override val isOpen = true
        override suspend fun send(text: String) { sent += wsJson.decodeFromString(ServerMessage.serializer(), text) }
        override suspend fun send(bytes: ByteArray) = error("unused")
        override suspend fun close(code: Int, reason: String) { incoming.close() }
        fun say(message: ClientMessage) =
            incoming.trySend(WebSocketMessage.Text(wsJson.encodeToString(ClientMessage.serializer(), message)))
        val floor get() = sent.filterIsInstance<ServerMessage.Floor>().map { it.holderId != null }
    }

    @Test
    fun `the floor is taken back after the talk limit, counted from the latest request`() = runTest {
        val session = FakeSession()
        launch { serve(session, Room(), 1, SessionUser(1, "이름", Role.MEMBER)) }
        session.say(ClientMessage.FloorRequest)
        advanceTimeBy(MAX_TALK_MS / 2)
        session.say(ClientMessage.FloorRelease)
        session.say(ClientMessage.FloorRequest)
        advanceTimeBy(MAX_TALK_MS - 1)
        assertEquals(listOf(true, false, true), session.floor)
        advanceTimeBy(2)
        runCurrent()
        assertEquals(listOf(true, false, true, false), session.floor)
        session.incoming.close()
    }
}
