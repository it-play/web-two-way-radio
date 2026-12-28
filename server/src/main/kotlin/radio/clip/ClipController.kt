package radio.clip

import io.vaxcer.web.annotation.Controller
import io.vaxcer.web.annotation.FormField
import io.vaxcer.web.annotation.GetMapping
import io.vaxcer.web.annotation.PathVariable
import io.vaxcer.web.annotation.PostMapping
import io.vaxcer.web.annotation.RequestParam
import io.vaxcer.web.error.ResponseStatusException
import io.vaxcer.web.http.FilePart
import io.vaxcer.web.http.HttpStatus
import io.vaxcer.web.http.ResponseEntity
import java.nio.file.Path
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.UUID
import radio.ChannelMemberDto
import radio.ClipDto
import radio.ClipStatus
import radio.ServerMessage
import radio.auth.currentUser
import radio.channel.Channels
import radio.live.Rooms
import radio.push.PushService

private val AUDIO_TYPES = setOf("audio/webm", "audio/mp4")
private val FILE_TIME = DateTimeFormatter.ofPattern("yyyyMMdd_HHmmss").withZone(ZoneId.of("Asia/Seoul"))

@Controller
class ClipController(
    private val clips: Clips,
    private val channels: Channels,
    private val audio: AudioStore,
    private val rooms: Rooms,
    private val push: PushService,
) {
    /** Safe to retry: a clip that is already stored is returned unchanged. */
    @PostMapping("/channels/{channelId}/clips")
    suspend fun upload(
        @PathVariable channelId: Long,
        @FormField clipId: UUID,
        @FormField startedAt: Long,
        @FormField durationMs: Long,
        @FormField textV1: String? = null,
        @FormField file: FilePart,
    ): ClipDto {
        val user = currentUser()
        channels.requireMember(channelId, user.id)
        val mime = file.contentType.substringBefore(';').trim()
        if (mime !in AUDIO_TYPES || file.size == 0L) {
            throw ResponseStatusException(HttpStatus.BAD_REQUEST, "webm 또는 mp4 음성 파일이 필요합니다")
        }
        val clip = Clip(
            clipId, channelId, user.id, user.name, Instant.ofEpochMilli(cleanStartedAt(startedAt)),
            cleanDuration(durationMs), mime, cleanText(textV1), null, null, ClipStatus.UPLOADED, 0,
        )
        val new = NewClip(
            clip.id, channelId, user.id, clip.startedAt, clip.durationMs, mime, file.size, clip.textV1,
        )
        if (!clips.insert(new) { file.transferTo(audio.path(clip)) }) {
            val existing = clips.find(clipId)
            if (existing?.userId != user.id || existing.channelId != channelId) {
                throw ResponseStatusException(HttpStatus.CONFLICT, "이미 사용한 clipId입니다")
            }
            return existing.toDto()
        }
        val room = rooms[channelId]
        room.broadcast(ServerMessage.Clip(clip.toDto()))
        push.notifyMembers(channelId, except = room.userIds() + user.id)
        return clip.toDto()
    }

    @GetMapping("/channels/{channelId}/clips")
    suspend fun history(
        @PathVariable channelId: Long,
        @RequestParam from: Long? = null,
        @RequestParam to: Long? = null,
        @RequestParam userId: Long? = null,
        @RequestParam q: String? = null,
        @RequestParam before: UUID? = null,
    ): List<ClipDto> {
        channels.requireMember(channelId, currentUser().id)
        return clips.history(
            channelId,
            from?.let(Instant::ofEpochMilli),
            to?.let(Instant::ofEpochMilli),
            userId,
            q?.trim()?.ifEmpty { null },
            before,
        ).map { it.toDto() }
    }

    /** Names for the speaker filter. */
    @GetMapping("/channels/{channelId}/members")
    suspend fun members(@PathVariable channelId: Long): List<ChannelMemberDto> {
        channels.requireMember(channelId, currentUser().id)
        return channels.members(channelId)
    }

    @GetMapping("/clips/{id}/audio")
    suspend fun audio(@PathVariable id: UUID, @RequestParam download: Boolean = false): ResponseEntity<Path> {
        val clip = clips.find(id) ?: throw ResponseStatusException(HttpStatus.NOT_FOUND, "녹음이 없습니다")
        channels.requireMember(clip.channelId, currentUser().id)
        val response = ResponseEntity.ok(audio.path(clip))
            .header("Content-Type", clip.mime)
            .header("X-Content-Type-Options", "nosniff")
        if (!download) return response
        val extension = clip.fileName.substringAfterLast('.')
        return response.attachment("무전_${FILE_TIME.format(clip.startedAt)}_${clip.userName}.$extension")
    }

    /** The service worker reads this to describe a notification. */
    @GetMapping("/clips/latest")
    suspend fun latest(): ClipDto =
        clips.latestFor(currentUser().id)?.toDto() ?: throw ResponseStatusException(HttpStatus.NOT_FOUND, "녹음이 없습니다")
}
