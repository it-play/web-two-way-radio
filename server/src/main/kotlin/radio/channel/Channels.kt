package radio.channel

import io.vaxcer.core.Repository
import io.vaxcer.data.DatabaseClient
import io.vaxcer.web.error.ResponseStatusException
import io.vaxcer.web.http.HttpStatus
import radio.AdminChannelDto
import radio.ChannelDto
import radio.ChannelMemberDto

@Repository
class Channels(private val db: DatabaseClient) {
    suspend fun of(userId: Long): List<ChannelDto> =
        db.sql(
            """
            SELECT c.id, c.name FROM channel c JOIN channel_member m ON m.channel_id = c.id
            WHERE m.user_id = :userId ORDER BY c.name
            """,
        ).bind("userId", userId).mapTo<ChannelDto>().list()

    suspend fun requireMember(channelId: Long, userId: Long) {
        val member = db.sql("SELECT count(*) FROM channel_member WHERE channel_id = :channelId AND user_id = :userId")
            .bind("channelId", channelId).bind("userId", userId).mapTo<Long>().one()
        if (member == 0L) throw ResponseStatusException(HttpStatus.FORBIDDEN, "채널 멤버가 아닙니다")
    }

    suspend fun members(channelId: Long): List<ChannelMemberDto> =
        db.sql(
            """
            SELECT u.id, u.name FROM channel_member m JOIN app_user u ON u.id = m.user_id
            WHERE m.channel_id = :channelId ORDER BY u.name, u.id
            """,
        ).bind("channelId", channelId).mapTo<ChannelMemberDto>().list()

    suspend fun all(): List<AdminChannelDto> {
        data class Member(val channelId: Long, val userId: Long)
        val members = db.sql("SELECT channel_id, user_id FROM channel_member")
            .map { Member(it.get("channel_id"), it.get("user_id")) }.list()
            .groupBy({ it.channelId }, { it.userId })
        return db.sql("SELECT id, name FROM channel ORDER BY name").mapTo<ChannelDto>().list()
            .map { AdminChannelDto(it.id, it.name, members[it.id].orEmpty()) }
    }

    /** Returns null when the name is taken. */
    suspend fun create(name: String): ChannelDto? =
        db.sql("INSERT INTO channel (name) VALUES (:name) ON CONFLICT (name) DO NOTHING RETURNING id, name")
            .bind("name", name).mapTo<ChannelDto>().oneOrNull()

    suspend fun setMembers(channelId: Long, userIds: Set<Long>) = db.transactional {
        db.sql("DELETE FROM channel_member WHERE channel_id = :channelId").bind("channelId", channelId).execute()
        for (userId in userIds) {
            db.sql("INSERT INTO channel_member (channel_id, user_id) VALUES (:channelId, :userId)")
                .bind("channelId", channelId).bind("userId", userId).execute()
        }
    }
}
