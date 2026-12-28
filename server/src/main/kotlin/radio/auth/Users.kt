package radio.auth

import io.vaxcer.core.Repository
import io.vaxcer.data.DatabaseClient
import radio.CreateUserRequest
import radio.Role
import radio.UserDto

data class Credentials(val id: Long, val passwordHash: String)

@Repository
class Users(private val db: DatabaseClient) {
    suspend fun none(): Boolean = db.sql("SELECT count(*) FROM app_user").mapTo<Long>().one() == 0L

    suspend fun all(): List<UserDto> =
        db.sql("SELECT id, login_id, name, department, role, active FROM app_user ORDER BY name, id")
            .mapTo<UserDto>().list()

    suspend fun credentials(loginId: String): Credentials? =
        db.sql("SELECT id, password_hash FROM app_user WHERE login_id = :loginId AND active")
            .bind("loginId", loginId).mapTo<Credentials>().oneOrNull()

    /** Returns null when the login ID is taken. */
    suspend fun create(user: CreateUserRequest): UserDto? =
        db.sql(
            """
            INSERT INTO app_user (login_id, name, department, password_hash, role)
            VALUES (:loginId, :name, :department, :hash, :role)
            ON CONFLICT (login_id) DO NOTHING
            RETURNING id, login_id, name, department, role, active
            """,
        )
            .bind("loginId", user.loginId)
            .bind("name", user.name)
            .bind("department", user.department)
            .bind("hash", hashPassword(user.password))
            .bind("role", user.role.name)
            .mapTo<UserDto>().oneOrNull()

    suspend fun setActive(id: Long, active: Boolean): Long =
        db.sql("UPDATE app_user SET active = :active WHERE id = :id").bind("active", active).bind("id", id).execute()

    suspend fun setPassword(id: Long, password: String): Long =
        db.sql("UPDATE app_user SET password_hash = :hash WHERE id = :id")
            .bind("hash", hashPassword(password)).bind("id", id).execute()
}
