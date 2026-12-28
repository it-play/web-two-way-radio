package radio.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import org.jetbrains.compose.web.ExperimentalComposeWebApi
import org.jetbrains.compose.web.attributes.InputType
import org.jetbrains.compose.web.attributes.max
import org.jetbrains.compose.web.attributes.min
import org.jetbrains.compose.web.dom.A
import org.jetbrains.compose.web.dom.Article
import org.jetbrains.compose.web.dom.Button
import org.jetbrains.compose.web.dom.Div
import org.jetbrains.compose.web.dom.H2
import org.jetbrains.compose.web.dom.H3
import org.jetbrains.compose.web.dom.Input
import org.jetbrains.compose.web.dom.P
import org.jetbrains.compose.web.dom.Span
import org.jetbrains.compose.web.dom.TagElement
import org.jetbrains.compose.web.dom.Text
import org.w3c.dom.HTMLElement
import radio.Api
import radio.ClipDto
import radio.ClipStatus
import radio.MAX_TALK_MS
import radio.diffWords

/** Shorter text is its own summary. */
private const val SUMMARY_FROM_LENGTH = 60

@Composable
fun ClipRow(clip: ClipDto, player: Player) {
    var comparing by remember { mutableStateOf(false) }
    val text = clip.textV2 ?: clip.textV1
    val v1 = clip.textV1
    val v2 = clip.textV2

    Article({ classes("clip") }) {
        Span({ classes("time") }) { Text(clock(clip.startedAt)) }
        Div({ classes("body") }) {
            P({ classes("name") }) { Text(clip.userName) }
            when {
                !text.isNullOrBlank() -> P({ classes("text") }) { Text(text) }
                clip.status == ClipStatus.DONE -> P({ classes("text", "none") }) { Text("말소리가 없는 녹음입니다.") }
                clip.status == ClipStatus.FAILED ->
                    P({ classes("text", "none") }) { Text("글로 옮기지 못했습니다. 녹음을 들어 보세요.") }
                else -> P({ classes("text", "none") }) { Text("글로 옮기는 중입니다.") }
            }
            clip.summary?.takeIf { it.isNotBlank() && text.orEmpty().length >= SUMMARY_FROM_LENGTH }?.let {
                P({ classes("summary") }) { Text("요약: $it") }
            }
            if (clip.status != ClipStatus.PENDING) Playback(clip, player)
        }
        if (clip.status != ClipStatus.PENDING) {
            Menu("⋯", "${clip.userName} ${clock(clip.startedAt)} 무전 메뉴") {
                A(Api.audioUrl(clip.id, download = true)) { Text("녹음 다운로드") }
                if (v1 != null && !v2.isNullOrBlank()) Button({ onClick { comparing = true } }) { Text("버전 비교") }
            }
        }
    }
    if (comparing && v1 != null && v2 != null) Comparison(v1, v2) { comparing = false }
}

@Composable
private fun Playback(clip: ClipDto, player: Player) {
    val playing = player.clipId == clip.id
    val seconds = (clip.durationMs / 1000.0).coerceAtLeast(0.1)
    Div({ classes("playback") }) {
        Button({
            classes("play")
            attr("aria-label", if (playing) "정지" else "재생")
            onClick { player.toggle(clip.id) }
        }) { Text(if (playing) "■" else "▶") }
        Input(InputType.Range) {
            // As long as the transmission was, so a glance down the log shows who talked how much.
            style { property("--share", (clip.durationMs.toDouble() / MAX_TALK_MS).toString()) }
            attr("aria-label", "재생 위치")
            min("0")
            max(seconds.toString())
            attr("step", "0.1")
            value(if (playing) player.position.coerceAtMost(seconds) else 0.0)
            onInput { event ->
                if (!playing) player.toggle(clip.id)
                event.value?.let { player.seek(it.toDouble()) }
            }
        }
        Span { Text(length(clip.durationMs)) }
    }
}

/** What the browser heard and what the server corrected. Green is used nowhere else in the interface. */
@OptIn(ExperimentalComposeWebApi::class)
@Composable
private fun Comparison(v1: String, v2: String, close: () -> Unit) {
    val parts = remember(v1, v2) { diffWords(v1, v2) }
    TagElement<HTMLElement>("dialog", {
        classes("compare")
        attr("aria-label", "버전 비교")
        ref { element ->
            element.addEventListener("close", { close() })
            element.asDynamic().showModal()
            onDispose { }
        }
    }) {
        H2 { Text("버전 비교") }
        H3 { Text("v1 말할 때 받아쓴 글") }
        P { Text(v1) }
        H3 { Text("v2 서버가 교정한 글") }
        P {
            parts.forEachIndexed { index, part ->
                if (index > 0) Text(" ")
                if (part.changed) TagElement<HTMLElement>("ins", {}) { Text(part.text) } else Text(part.text)
            }
        }
        P({ classes("note") }) {
            Text(if (parts.any { it.changed }) "초록색은 v1과 달라진 부분입니다." else "v1과 달라진 단어가 없습니다.")
        }
        Button({ classes("primary"); onClick { close() } }) { Text("닫기") }
    }
}
