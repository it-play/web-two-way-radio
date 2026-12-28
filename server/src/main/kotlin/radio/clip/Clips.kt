package radio.clip

import io.vaxcer.core.Repository
import io.vaxcer.data.DatabaseClient
import java.time.Instant
import java.util.UUID
import radio.ClipDto
import radio.ClipStatus
import radio.MAX_TALK_MS
import radio.PAGE_SIZE

private const val MAX_TEXT_LENGTH = 10_000

// A bad value from a client clock or recognizer must not lose the recording, so these clamp instead of rejecting.
fun cleanStartedAt(millis: Long) = millis.coerceIn(0, System.currentTimeMillis())
fun cleanDuration(millis: Long) = millis.coerceIn(0, MAX_TALK_MS)
fun cleanText(text: String?) = text?.trim()?.take(MAX_TEXT_LENGTH)?.ifEmpty { null }

data class Clip(
    val id: UUID,
    val channelId: Long,
    val userId: Long,
    val userName: String,
    val startedAt: Instant,
    val durationMs: Long,
    val mime: String,
    val textV1: String?,
    val textV2: String?,
    val summary: String?,
    val status: ClipStatus,
    val attempts: Int,
) {
    val fileName get() = "$id.${if (mime == "audio/mp4") "m4a" else "webm"}"

    fun toDto() = ClipDto(
        id.toString(), channelId, userId, userName, startedAt.toEpochMilli(), durationMs, textV1, textV2, summary, status,
    )
}

data class NewClip(
    val id: UUID,
    val channelId: Long,
    val userId: Long,
    val startedAt: Instant,
    val durationMs: Long,
    val mime: String,
    val sizeBytes: Long,
    val textV1: String?,
)

private const val SELECT = """
    SELECT c.id, c.channel_id, c.user_id, u.name AS user_name, c.started_at, c.duration_ms, c.mime,
           c.text_v1, c.text_v2, c.summary, c.status, c.attempts
    FROM clip c JOIN app_user u ON u.id = c.user_id
"""

@Repository
class Clips(private val db: DatabaseClient) {
    suspend fun find(id: UUID): Clip? = db.sql("$SELECT WHERE c.id = :id").bind("id", id).mapTo<Clip>().oneOrNull()

    /** Runs [store] in the same transaction. Returns false without running it when the clip already exists. */
    suspend fun insert(clip: NewClip, store: suspend () -> Unit): Boolean = db.transactional {
        val inserted = db.sql(
            """
            INSERT INTO clip (id, channel_id, user_id, started_at, duration_ms, mime, size_bytes, text_v1)
            VALUES (:id, :channelId, :userId, :startedAt, :durationMs, :mime, :sizeBytes, :textV1)
            ON CONFLICT (id) DO NOTHING
            """,
        )
            .bind("id", clip.id)
            .bind("channelId", clip.channelId)
            .bind("userId", clip.userId)
            .bind("startedAt", clip.startedAt)
            .bind("durationMs", clip.durationMs)
            .bind("mime", clip.mime)
            .bind("sizeBytes", clip.sizeBytes)
            .bindNullable("textV1", clip.textV1)
            .execute() == 1L
        if (inserted) store()
        inserted
    }

    /** Newest first. [before] is the last clip ID of the previous page. */
    suspend fun history(
        channelId: Long,
        from: Instant?,
        to: Instant?,
        userId: Long?,
        text: String?,
        before: UUID?,
    ): List<Clip> {
        val sql = buildString {
            append("$SELECT WHERE c.channel_id = :channelId")
            if (from != null) append(" AND c.started_at >= :from")
            if (to != null) append(" AND c.started_at < :to")
            if (userId != null) append(" AND c.user_id = :userId")
            if (text != null) {
                append(" AND position(lower(:text) IN lower(concat_ws(' ', coalesce(c.text_v2, c.text_v1), c.summary))) > 0")
            }
            if (before != null) append(" AND (c.started_at, c.id) < (SELECT started_at, id FROM clip WHERE id = :before)")
            append(" ORDER BY c.started_at DESC, c.id DESC LIMIT $PAGE_SIZE")
        }
        var query = db.sql(sql).bind("channelId", channelId)
        if (from != null) query = query.bind("from", from)
        if (to != null) query = query.bind("to", to)
        if (userId != null) query = query.bind("userId", userId)
        if (text != null) query = query.bind("text", text)
        if (before != null) query = query.bind("before", before)
        return query.mapTo<Clip>().list()
    }

    suspend fun latestFor(userId: Long): Clip? =
        db.sql(
            """
            $SELECT JOIN channel_member m ON m.channel_id = c.channel_id AND m.user_id = :userId
            WHERE c.user_id <> :userId ORDER BY c.created_at DESC LIMIT 1
            """,
        ).bind("userId", userId).mapTo<Clip>().oneOrNull()

    suspend fun unprocessed(limit: Int): List<Clip> =
        db.sql("$SELECT WHERE c.status = 'UPLOADED' ORDER BY c.created_at LIMIT :limit")
            .bind("limit", limit).mapTo<Clip>().list()

    suspend fun markDone(id: UUID, text: String, summary: String?) {
        db.sql(
            """
            UPDATE clip SET text_v2 = :text, summary = :summary, status = 'DONE', processed_at = now(), last_error = NULL
            WHERE id = :id
            """,
        ).bind("text", text).bindNullable("summary", summary).bind("id", id).execute()
    }

    suspend fun markFailedAttempt(id: UUID, error: String, giveUp: Boolean) {
        db.sql("UPDATE clip SET attempts = attempts + 1, last_error = :error, status = :status WHERE id = :id")
            .bind("error", error.take(500))
            .bind("status", (if (giveUp) ClipStatus.FAILED else ClipStatus.UPLOADED).name)
            .bind("id", id).execute()
    }
}
