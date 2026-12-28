package radio.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import kotlinx.browser.localStorage
import kotlinx.browser.window
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import org.jetbrains.compose.web.attributes.InputType
import org.jetbrains.compose.web.attributes.disabled
import org.jetbrains.compose.web.attributes.placeholder
import org.jetbrains.compose.web.attributes.selected
import org.jetbrains.compose.web.dom.Button
import org.jetbrains.compose.web.dom.Div
import org.jetbrains.compose.web.dom.Footer
import org.jetbrains.compose.web.dom.Header
import org.jetbrains.compose.web.dom.Input
import org.jetbrains.compose.web.dom.Main
import org.jetbrains.compose.web.dom.Option
import org.jetbrains.compose.web.dom.P
import org.jetbrains.compose.web.dom.Select
import org.jetbrains.compose.web.dom.Span
import org.jetbrains.compose.web.dom.Text
import org.w3c.dom.events.Event
import radio.Api
import radio.ApiException
import radio.ChannelDto
import radio.ChannelMemberDto
import radio.ClipDto
import radio.ClipStatus
import radio.HistoryFilter
import radio.MAX_TALK_MS
import radio.MeDto
import radio.PAGE_SIZE
import radio.ROOM_CAPACITY
import radio.Role
import radio.live.Connection
import radio.live.LiveSession
import radio.live.Talk
import radio.live.UploadQueue

private const val LAST_CHANNEL = "channel"
private const val RETRY_UPLOAD_MS = 60_000L

@Composable
fun RadioScreen(me: MeDto, reload: () -> Unit) {
    var admin by remember { mutableStateOf(false) }
    var channel by remember(me) {
        val last = localStorage.getItem(LAST_CHANNEL)
        mutableStateOf(me.channels.firstOrNull { it.id.toString() == last } ?: me.channels.firstOrNull())
    }
    val scope = rememberCoroutineScope()

    if (admin) return AdminScreen(close = { admin = false; reload() })

    Header({ classes("top") }) {
        if (me.channels.isNotEmpty()) {
            Select({
                classes("channel")
                attr("aria-label", "채널")
                onChange { event ->
                    channel = me.channels.first { it.id.toString() == event.value }
                    localStorage.setItem(LAST_CHANNEL, event.value.orEmpty())
                }
            }) {
                me.channels.forEach {
                    Option(it.id.toString(), { if (it.id == channel?.id) selected() }) { Text(it.name) }
                }
            }
        }
        Menu("설정", "설정") {
            P({ classes("who") }) { Text(me.name) }
            me.vapidPublicKey?.let { PushItem(it) }
            if (me.role == Role.ADMIN) Button({ onClick { admin = true } }) { Text("계정과 채널 관리") }
            Button({
                onClick {
                    scope.launch {
                        runCatching { Notifications.disable() }
                        runCatching { Api.logout() }
                        reload()
                    }
                }
            }) { Text("로그아웃") }
        }
    }

    when (val current = channel) {
        null -> Main({ classes("empty") }) {
            P {
                Text(
                    if (me.role == Role.ADMIN) "아직 들어간 채널이 없습니다. 설정에서 채널을 만들고 자신을 멤버로 추가하세요."
                    else "아직 들어간 채널이 없습니다. 관리자에게 채널 추가를 요청하세요.",
                )
            }
        }
        else -> key(current.id) { ChannelView(current, me, reload) }
    }
}

@Composable
private fun PushItem(vapidPublicKey: String) {
    var state by remember { mutableStateOf<PushState?>(null) }
    val scope = rememberCoroutineScope()
    LaunchedEffect(Unit) { state = runCatching { Notifications.state() }.getOrDefault(PushState.UNSUPPORTED) }
    fun change(action: suspend () -> PushState) {
        scope.launch {
            state = runCatching { action() }.getOrElse {
                console.warn("Changing notifications failed", it)
                Notifications.state()
            }
        }
    }
    when (state) {
        null -> Unit
        PushState.OFF -> Button({ onClick { change { Notifications.enable(vapidPublicKey) } } }) { Text("새 무전 알림 켜기") }
        PushState.ON -> Button({ onClick { change { Notifications.disable(); PushState.OFF } } }) { Text("새 무전 알림 끄기") }
        PushState.BLOCKED -> P { Text("알림이 차단되어 있습니다. 브라우저 설정에서 허용하세요.") }
        PushState.NEEDS_HOME_SCREEN -> P { Text("iPhone에서는 공유 메뉴에서 ‘홈 화면에 추가’한 뒤 알림을 켤 수 있습니다.") }
        PushState.UNSUPPORTED -> P { Text("이 브라우저는 알림을 지원하지 않습니다.") }
    }
}

@Composable
private fun ChannelView(channel: ChannelDto, me: MeDto, reload: () -> Unit) {
    val scope = rememberCoroutineScope()
    val clips = remember { mutableStateListOf<ClipDto>() }
    val player = remember { Player() }
    var filter by remember { mutableStateOf(HistoryFilter()) }
    var hasMore by remember { mutableStateOf(false) }
    var problem by remember { mutableStateOf<String?>(null) }

    val live = remember {
        lateinit var session: LiveSession
        val queue = UploadQueue(me.id) { session.talk != Talk.IDLE }
        session = LiveSession(
            channel.id, me, queue, scope,
            onClip = { clip, missedLive ->
                val index = clips.indexOfFirst { it.id == clip.id }
                val older = clips.indexOfFirst { it.startedAt <= clip.startedAt }
                when {
                    index >= 0 -> if (clip.status != ClipStatus.PENDING) clips[index] = clip
                    filter.active -> Unit
                    older >= 0 -> clips.add(older, clip)
                    // Older than everything shown. When there are more pages, it comes with one of them.
                    !hasMore -> clips.add(clip)
                }
                if (missedLive) player.enqueue(clip.id)
            },
            onAccessLost = reload,
        )
        session to queue
    }
    val (session, queue) = live

    suspend fun load(before: String? = null) {
        try {
            val page = Api.history(channel.id, filter, before)
            if (before == null) clips.clear()
            clips += page.filter { loaded -> clips.none { it.id == loaded.id } }
            hasMore = page.size == PAGE_SIZE
            problem = null
        } catch (e: ApiException) {
            if (e.status == 401) reload() else problem = e.message
        }
    }

    // Reloads after a reconnect too, because clips may have arrived in between.
    LaunchedEffect(filter, session.connection == Connection.LIVE) { load() }
    LaunchedEffect(Unit) {
        while (true) {
            queue.flush()
            delay(RETRY_UPLOAD_MS)
        }
    }
    LaunchedEffect(session.speaker, session.talk) {
        // A recording playing over live voice makes both useless.
        if (session.speaker != null || session.talk != Talk.IDLE) player.stop()
    }
    DisposableEffect(Unit) {
        val online = { _: Event -> scope.launch { queue.flush() }; Unit }
        window.addEventListener("online", online)
        onDispose {
            window.removeEventListener("online", online)
            player.stop()
            session.leave()
        }
    }

    Main({ classes("log") }) {
        // The list is drawn bottom-up, so the newest clip stays next to the talk key.
        Dock(session, queue.waiting)
        Div({ classes("clips") }) {
            problem?.let { P({ classes("problem"); attr("role", "alert") }) { Text(it) } }
            if (clips.isEmpty() && problem == null) {
                P({ classes("empty") }) {
                    Text(if (filter.active) "조건에 맞는 무전이 없습니다." else "아직 무전이 없습니다. 첫 무전을 보내 보세요.")
                }
            }
            clips.forEachIndexed { index, clip ->
                key(clip.id) { ClipRow(clip, player) }
                val older = clips.getOrNull(index + 1)
                if (older == null || day(older.startedAt) != day(clip.startedAt)) {
                    P({ classes("day") }) { Text(day(clip.startedAt)) }
                }
            }
            if (hasMore) {
                Button({ classes("more"); onClick { scope.launch { load(before = clips.last().id) } } }) {
                    Text("이전 무전 더 보기")
                }
            }
        }
        Filters(channel.id, filter) { filter = it }
    }
}

@Composable
private fun Filters(channelId: Long, filter: HistoryFilter, change: (HistoryFilter) -> Unit) {
    var members by remember { mutableStateOf(emptyList<ChannelMemberDto>()) }
    var text by remember { mutableStateOf(filter.text) }
    LaunchedEffect(Unit) { members = runCatching { Api.members(channelId) }.getOrDefault(emptyList()) }
    LaunchedEffect(text) {
        if (text == filter.text) return@LaunchedEffect
        delay(300)
        change(filter.copy(text = text))
    }

    Div({ classes("filters"); attr("role", "search") }) {
        Input(InputType.Search) {
            attr("aria-label", "내용 검색")
            placeholder("내용 검색")
            value(text)
            onInput { text = it.value }
        }
        Input(InputType.Date) {
            attr("aria-label", "날짜")
            onInput { event ->
                val range = dayRange(event.value)
                change(filter.copy(from = range?.first, to = range?.second))
            }
        }
        Select({
            attr("aria-label", "말한 사람")
            onChange { change(filter.copy(userId = it.value?.toLongOrNull())) }
        }) {
            Option("") { Text("모든 사람") }
            members.forEach { Option(it.id.toString()) { Text(it.name) } }
        }
    }
}

@Composable
private fun Dock(session: LiveSession, waiting: Int) {
    val speaker = session.speaker
    val talking = session.talk == Talk.TALKING
    var left by remember { mutableStateOf(MAX_TALK_MS) }
    LaunchedEffect(talking) {
        left = MAX_TALK_MS
        while (talking) {
            delay(1_000)
            left = (left - 1_000).coerceAtLeast(0)
        }
    }

    Footer({ classes("dock") }) {
        Div({ classes("presence") }) {
            P({ classes("status"); attr("role", "status") }) { Text(presence(session)) }
            if (session.connection == Connection.LIVE) {
                Button({ classes("plain"); onClick { session.leave() } }) { Text("나가기") }
            }
        }
        if (waiting > 0) P({ classes("status") }) { Text("이 기기에 보관 중인 녹음 ${waiting}개, 연결되면 올립니다.") }
        session.problem?.let { P({ classes("problem"); attr("role", "alert") }) { Text(it) } }
        if (session.caption.isNotEmpty()) P({ classes("caption") }) { Text(session.caption) }

        when {
            session.connection != Connection.LIVE -> Button({
                classes("key", "join")
                if (session.connection == Connection.CONNECTING) disabled()
                onClick { session.join() }
            }) { Text("채널 입장") }
            talking -> Button({
                classes("key", "talking")
                onClick { session.stopTalking() }
            }) {
                Text("무전종료")
                Span({ classes("left") }) { Text("${length(left)} 남음") }
            }
            speaker != null -> Button({ classes("key", "locked"); disabled() }) { Text("${speaker.name}님 무전 중") }
            else -> Button({
                classes("key")
                if (session.talk == Talk.STARTING) disabled()
                onClick { session.startTalking() }
            }) { Text("무전시작") }
        }
    }
}

private fun presence(session: LiveSession) = when (session.connection) {
    Connection.OFF -> "입장하면 실시간으로 듣고 말할 수 있습니다."
    Connection.CONNECTING -> "연결하고 있습니다."
    Connection.FULL -> "정원 ${ROOM_CAPACITY}명이 모두 찼습니다. 자리가 나면 다시 입장하세요."
    Connection.LIVE -> buildString {
        append("${session.peers.size + 1}명 접속")
        if (session.unreachable > 0) append(", ${session.unreachable}명은 실시간 대신 녹음으로 전달")
    }
}
