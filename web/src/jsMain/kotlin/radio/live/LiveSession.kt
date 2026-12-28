package radio.live

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import kotlinx.browser.window
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import org.w3c.dom.CloseEvent
import org.w3c.dom.MessageEvent
import org.w3c.dom.WebSocket
import radio.Api
import radio.ApiException
import radio.CLOSE_ROOM_FULL
import radio.ClientMessage
import radio.ClipDto
import radio.ClipStatus
import radio.MeDto
import radio.Peer
import radio.ServerMessage
import radio.WS_BASE
import radio.wsJson
import kotlin.js.Date

private const val MAX_RECONNECT_DELAY_MS = 30_000L

enum class Connection { OFF, CONNECTING, LIVE, FULL }

enum class Talk { IDLE, STARTING, TALKING }

/** One user's presence in one channel: who is here, who is talking, and this user's own transmission. */
class LiveSession(
    private val channelId: Long,
    private val me: MeDto,
    private val queue: UploadQueue,
    private val scope: CoroutineScope,
    private val onClip: (clip: ClipDto, missedLive: Boolean) -> Unit,
    private val onAccessLost: () -> Unit,
) {
    var connection by mutableStateOf(Connection.OFF)
        private set
    var talk by mutableStateOf(Talk.IDLE)
        private set
    var speaker by mutableStateOf<Peer?>(null)
        private set

    /** What the current speaker, possibly this user, has said so far. */
    var caption by mutableStateOf("")
        private set
    var problem by mutableStateOf<String?>(null)
    val peers = mutableStateListOf<Peer>()

    /** Members without a direct connection. They get recordings instead of live voice. */
    var unreachable by mutableStateOf(0)
        private set

    private var selfId = ""
    private var connecting: Job? = null
    private var socket: WebSocket? = null
    private var mesh: Mesh? = null
    private var recorder: Recorder? = null
    private var dictation: Dictation? = null
    private var clipId = ""
    private var startedAt = 0L
    private var reconnectDelay = 1_000L

    // Users whose last transmission did not reach this browser live.
    private val missed = mutableSetOf<Long>()

    fun join() {
        if (connection == Connection.LIVE || connection == Connection.CONNECTING) return
        connection = Connection.CONNECTING
        connect(waitMs = 0)
        scope.launch { Dictation.prepare() }
    }

    private fun connect(waitMs: Long) {
        connecting = scope.launch {
            delay(waitMs)
            val ticket = try {
                Api.ticket(channelId)
            } catch (e: ApiException) {
                // The session ended, or an administrator took this user out of the channel.
                if (e.status == 401 || e.status == 403) onAccessLost() else reconnect()
                return@launch
            }
            val socket = WebSocket("$WS_BASE/ws/channels/$channelId?ticket=$ticket")
            this@LiveSession.socket = socket
            socket.onmessage = { event: MessageEvent ->
                receive(wsJson.decodeFromString(ServerMessage.serializer(), event.data as String))
            }
            socket.onclose = { event ->
                if (this@LiveSession.socket === socket) closed((event as CloseEvent).code.toInt())
            }
        }
    }

    private fun reconnect() {
        connect(reconnectDelay)
        reconnectDelay = (reconnectDelay * 2).coerceAtMost(MAX_RECONNECT_DELAY_MS)
    }

    fun leave() {
        connecting?.cancel()
        val socket = socket
        this.socket = null
        stopTalking()
        reset(Connection.OFF)
        socket?.close()
    }

    /** Must run from a click: browsers ask for the microphone only then. */
    fun startTalking() {
        if (talk != Talk.IDLE || speaker != null || connection != Connection.LIVE) return
        talk = Talk.STARTING
        problem = null
        scope.launch {
            // The microphone comes first, so a permission prompt does not keep the channel occupied.
            val opened = runCatching { Recorder.open() }.getOrElse {
                talk = Talk.IDLE
                problem = "마이크를 쓸 수 없습니다. 브라우저 설정에서 마이크를 허용하세요."
                return@launch
            }
            if (talk != Talk.STARTING || connection != Connection.LIVE) {
                opened.release()
                talk = Talk.IDLE
                return@launch
            }
            recorder = opened
            send(ClientMessage.FloorRequest)
        }
    }

    fun stopTalking() {
        val recorder = recorder ?: return
        this.recorder = null
        if (talk != Talk.TALKING) {
            recorder.release()
            talk = Talk.IDLE
            return
        }
        val dictation = dictation
        val clipId = clipId
        val startedAt = startedAt
        val durationMs = Date.now().toLong() - startedAt
        mesh?.talk(null)
        send(ClientMessage.FloorRelease)
        // Not tied to this channel's scope: leaving the channel must not lose the recording.
        keepAlive.launch {
            try {
                val blob = recorder.stop()
                val text = dictation?.stop()
                if (text != null) send(ClientMessage.ClipText(clipId, startedAt, durationMs, text))
                if (blob.size.toDouble() > 0) {
                    queue.add(QueuedClip(clipId, me.id, channelId, startedAt, durationMs, text, blob))
                }
            } catch (e: Throwable) {
                console.error("Saving the recording failed", e)
                problem = "녹음을 저장하지 못했습니다. 브라우저의 저장 공간을 확인하세요."
            }
            talk = Talk.IDLE
            queue.flush()
        }
    }

    private fun receive(message: ServerMessage) {
        when (message) {
            is ServerMessage.Welcome -> {
                selfId = message.selfId
                reconnectDelay = 1_000L
                peers.clear()
                peers += message.peers
                val mesh = Mesh(
                    scope,
                    signal = { to, data -> send(ClientMessage.Signal(to, data)) },
                    onCaption = { from, text -> if (from == speaker?.id) caption = text },
                    onChange = ::countUnreachable,
                )
                this.mesh = mesh
                connection = Connection.LIVE
                message.peers.forEach { mesh.call(it.id) }
                floor(message.holderId)
                countUnreachable()
                scope.launch { queue.flush() }
            }
            is ServerMessage.PeerJoined -> {
                peers += message.peer
                countUnreachable()
            }
            is ServerMessage.PeerLeft -> {
                peers.removeAll { it.id == message.peerId }
                mesh?.drop(message.peerId)
            }
            is ServerMessage.Signal -> mesh?.receive(message.from, message.data)
            is ServerMessage.Floor -> floor(message.holderId)
            ServerMessage.FloorDenied -> stopTalking()
            is ServerMessage.Clip -> {
                val clip = message.clip
                val missedLive = clip.status == ClipStatus.UPLOADED && clip.userId != me.id && missed.remove(clip.userId)
                onClip(clip, missedLive)
            }
        }
    }

    private fun floor(holderId: String?) {
        mesh?.listenTo(holderId)
        if (holderId == selfId) {
            transmit()
            return
        }
        // The server took the floor back, for example after the time limit.
        if (talk == Talk.TALKING) stopTalking()
        speaker = peers.firstOrNull { it.id == holderId }
        speaker?.let { if (mesh?.isConnected(it.id) != true) missed += it.userId else missed -= it.userId }
        caption = ""
    }

    private fun transmit() {
        val recorder = recorder
        if (recorder == null) {
            send(ClientMessage.FloorRelease)
            return
        }
        clipId = window.asDynamic().crypto.randomUUID() as String
        startedAt = Date.now().toLong()
        caption = ""
        talk = Talk.TALKING
        recorder.start()
        mesh?.talk(recorder.track)
        dictation = runCatching {
            Dictation.start(recorder.track) { text ->
                caption = text
                mesh?.caption(text)
            }
        }.getOrNull()
    }

    private fun closed(code: Int) {
        stopTalking()
        socket = null
        if (code == CLOSE_ROOM_FULL) return reset(Connection.FULL)
        reset(Connection.CONNECTING)
        reconnect()
    }

    private fun reset(connection: Connection) {
        mesh?.close()
        mesh = null
        peers.clear()
        speaker = null
        caption = ""
        unreachable = 0
        this.connection = connection
    }

    private fun countUnreachable() {
        unreachable = peers.count { mesh?.isConnected(it.id) != true }
    }

    private fun send(message: ClientMessage) {
        val socket = socket ?: return
        if (socket.readyState == WebSocket.OPEN) {
            socket.send(wsJson.encodeToString(ClientMessage.serializer(), message))
        }
    }

    private companion object {
        val keepAlive = kotlinx.coroutines.MainScope()
    }
}
