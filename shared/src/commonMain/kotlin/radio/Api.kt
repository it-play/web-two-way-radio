package radio

import kotlinx.serialization.Serializable

// Times are epoch milliseconds: the server serializes with Jackson and the browser with kotlinx.serialization.

const val ROOM_CAPACITY = 10
const val MAX_TALK_MS = 120_000L
const val PAGE_SIZE = 50

enum class Role { ADMIN, MEMBER }

@Serializable
data class LoginRequest(val loginId: String, val password: String)

@Serializable
data class ChannelDto(val id: Long, val name: String)

@Serializable
data class ChannelMemberDto(val id: Long, val name: String)

/** Opens one WebSocket within 30 seconds. */
@Serializable
data class TicketDto(val ticket: String)

@Serializable
data class MeDto(
    val id: Long,
    val name: String,
    val role: Role,
    val channels: List<ChannelDto>,
    /** Null when the server has no VAPID keys, so notifications are unavailable. */
    val vapidPublicKey: String?,
)

@Serializable
data class UserDto(
    val id: Long,
    val loginId: String,
    val name: String,
    val department: String,
    val role: Role,
    val active: Boolean,
)

@Serializable
data class CreateUserRequest(
    val loginId: String,
    val name: String,
    val department: String,
    val password: String,
    val role: Role,
)

/** Null fields stay unchanged. */
@Serializable
data class UpdateUserRequest(val active: Boolean? = null, val password: String? = null)

@Serializable
data class AdminChannelDto(val id: Long, val name: String, val memberIds: List<Long>)

@Serializable
data class CreateChannelRequest(val name: String)

@Serializable
data class ChannelMembersRequest(val userIds: List<Long>)

@Serializable
data class PushSubscriptionRequest(val endpoint: String)

/** [PENDING] clips exist only in live messages: the text has arrived, the recording has not. */
enum class ClipStatus { PENDING, UPLOADED, FAILED, DONE }

@Serializable
data class ClipDto(
    val id: String,
    val channelId: Long,
    val userId: Long,
    val userName: String,
    val startedAt: Long,
    val durationMs: Long,
    /** First pass from the speaker's browser. Null when the browser could not transcribe. */
    val textV1: String?,
    /** Corrected by the server. Null until processed, blank when the recording has no speech. */
    val textV2: String?,
    val summary: String?,
    val status: ClipStatus,
)
