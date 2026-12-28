package radio.auth

import io.vaxcer.core.Repository
import io.vaxcer.data.DatabaseClient
import java.security.MessageDigest
import java.time.Instant
import java.util.Base64
import kotlin.time.Duration.Companion.days
import kotlin.time.toJavaDuration
import radio.Role

const val SESSION_COOKIE = "session"
val SESSION_LIFETIME = 30.days

data class SessionUser(val id: Long, val name: String, val role: Role)

@Repository
class Sessions(private val db: DatabaseClient) {
    /** Returns the cookie value. Only its hash is stored, so a leaked table cannot be used to sign in. */
    suspend fun create(userId: Long): String {
        db.sql("DELETE FROM session WHERE expires_at < now()").execute()
        val token = Base64.getUrlEncoder().withoutPadding().encodeToString(randomBytes(32))
        db.sql("INSERT INTO session (token_hash, user_id, expires_at) VALUES (:hash, :userId, :expiresAt)")
            .bind("hash", hash(token))
            .bind("userId", userId)
            .bind("expiresAt", Instant.now() + SESSION_LIFETIME.toJavaDuration())
            .execute()
        return token
    }

    suspend fun find(token: String): SessionUser? =
        db.sql(
            """
            SELECT u.id, u.name, u.role FROM session s JOIN app_user u ON u.id = s.user_id
            WHERE s.token_hash = :hash AND s.expires_at > now() AND u.active
            """,
        ).bind("hash", hash(token)).mapTo<SessionUser>().oneOrNull()

    suspend fun delete(token: String) {
        db.sql("DELETE FROM session WHERE token_hash = :hash").bind("hash", hash(token)).execute()
    }

    suspend fun deleteAll(userId: Long) {
        db.sql("DELETE FROM session WHERE user_id = :userId").bind("userId", userId).execute()
    }

    private fun hash(token: String) =
        Base64.getEncoder().encodeToString(MessageDigest.getInstance("SHA-256").digest(token.toByteArray()))
}
