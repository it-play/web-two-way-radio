package radio

import kotlinx.browser.window
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.await
import kotlinx.serialization.KSerializer
import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.Json
import org.w3c.fetch.INCLUDE
import org.w3c.fetch.RequestCredentials
import org.w3c.fetch.RequestInit
import org.w3c.fetch.Response
import org.w3c.xhr.FormData
import radio.live.QueuedClip
import radio.live.jso

private val local = window.location.hostname == "localhost"

/** Vercel passes this path on to the server (vercel.json), so the session cookie belongs to the page's own site. */
val API_BASE = if (local) "http://localhost:8080" else "/web-two-way-radio/server"

/** Vercel does not pass WebSockets on, so they go straight to the server. */
val WS_BASE = if (local) "ws://localhost:8080" else "wss://kimtaeeun.site/web-two-way-radio/server"

/** [status] is 0 when the server could not be reached. */
class ApiException(val status: Int, message: String) : Exception(message)

data class HistoryFilter(
    val from: Long? = null,
    val to: Long? = null,
    val userId: Long? = null,
    val text: String = "",
) {
    val active get() = from != null || userId != null || text.isNotBlank()
}

object Api {
    private val json = Json { ignoreUnknownKeys = true }

    suspend fun login(loginId: String, password: String) {
        send("POST", "/auth/login", LoginRequest.serializer(), LoginRequest(loginId, password))
    }

    suspend fun logout() {
        request("POST", "/auth/logout")
    }

    suspend fun me(): MeDto = read(request("GET", "/me"), MeDto.serializer())

    suspend fun ticket(channelId: Long): String =
        read(request("POST", "/channels/$channelId/ticket"), TicketDto.serializer()).ticket

    suspend fun members(channelId: Long): List<ChannelMemberDto> =
        read(request("GET", "/channels/$channelId/members"), ListSerializer(ChannelMemberDto.serializer()))

    suspend fun history(channelId: Long, filter: HistoryFilter, before: String?): List<ClipDto> {
        val query = listOf(
            "from" to filter.from,
            "to" to filter.to,
            "userId" to filter.userId,
            "q" to filter.text.trim().ifEmpty { null },
            "before" to before,
        ).filter { it.second != null }.joinToString("&") { (key, value) -> "$key=${encode(value.toString())}" }
        return read(request("GET", "/channels/$channelId/clips?$query"), ListSerializer(ClipDto.serializer()))
    }

    suspend fun upload(clip: QueuedClip) {
        val form = FormData()
        form.append("clipId", clip.clipId)
        form.append("startedAt", clip.startedAt.toString())
        form.append("durationMs", clip.durationMs.toString())
        clip.text?.let { form.append("textV1", it) }
        form.append("file", clip.blob, "audio")
        request("POST", "/channels/${clip.channelId}/clips", form)
    }

    fun audioUrl(clipId: String, download: Boolean = false) =
        "$API_BASE/clips/$clipId/audio${if (download) "?download=1" else ""}"

    suspend fun subscribePush(endpoint: String) {
        send("PUT", "/push-subscriptions", PushSubscriptionRequest.serializer(), PushSubscriptionRequest(endpoint))
    }

    suspend fun unsubscribePush(endpoint: String) {
        send("DELETE", "/push-subscriptions", PushSubscriptionRequest.serializer(), PushSubscriptionRequest(endpoint))
    }

    suspend fun users(): List<UserDto> = read(request("GET", "/admin/users"), ListSerializer(UserDto.serializer()))

    suspend fun createUser(user: CreateUserRequest) {
        send("POST", "/admin/users", CreateUserRequest.serializer(), user)
    }

    suspend fun updateUser(id: Long, update: UpdateUserRequest) {
        send("PATCH", "/admin/users/$id", UpdateUserRequest.serializer(), update)
    }

    suspend fun adminChannels(): List<AdminChannelDto> =
        read(request("GET", "/admin/channels"), ListSerializer(AdminChannelDto.serializer()))

    suspend fun createChannel(name: String) {
        send("POST", "/admin/channels", CreateChannelRequest.serializer(), CreateChannelRequest(name))
    }

    suspend fun setMembers(channelId: Long, userIds: List<Long>) {
        send(
            "PUT", "/admin/channels/$channelId/members",
            ChannelMembersRequest.serializer(), ChannelMembersRequest(userIds),
        )
    }

    private suspend fun <T> send(method: String, path: String, serializer: KSerializer<T>, body: T): Response =
        request(method, path, json.encodeToString(serializer, body), "application/json")

    private suspend fun <T> read(response: Response, serializer: KSerializer<T>): T =
        json.decodeFromString(serializer, response.text().await())

    private suspend fun request(
        method: String,
        path: String,
        body: dynamic = undefined,
        contentType: String? = null,
    ): Response {
        val headers = jso { if (contentType != null) this["Content-Type"] = contentType }
        val response = try {
            window.fetch(
                API_BASE + path,
                RequestInit(
                    method = method, headers = headers, body = body, credentials = RequestCredentials.INCLUDE,
                ),
            ).await()
        } catch (e: CancellationException) {
            throw e
        } catch (_: Throwable) {
            throw ApiException(0, "서버에 연결할 수 없습니다. 네트워크를 확인하세요.")
        }
        if (!response.ok) throw ApiException(response.status.toInt(), errorMessage(response))
        return response
    }

    @Serializable
    private data class ErrorBody(val message: String? = null)

    private suspend fun errorMessage(response: Response): String {
        val status = response.status.toInt()
        val message = runCatching {
            json.decodeFromString(ErrorBody.serializer(), response.text().await()).message
        }.getOrNull()
        return when {
            status == 429 -> "요청이 많습니다. 1분 뒤에 다시 시도하세요."
            message != null -> message
            status == 401 -> "로그인이 필요합니다."
            else -> "요청을 처리하지 못했습니다. (오류 $status)"
        }
    }
}

fun encode(text: String): String = js("encodeURIComponent")(text) as String
