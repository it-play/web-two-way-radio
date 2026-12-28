package radio.auth

import io.vaxcer.web.annotation.Controller
import io.vaxcer.web.annotation.CookieValue
import io.vaxcer.web.annotation.GetMapping
import io.vaxcer.web.annotation.PostMapping
import io.vaxcer.web.annotation.RateLimit
import io.vaxcer.web.annotation.RequestBody
import io.vaxcer.web.error.ResponseStatusException
import io.vaxcer.web.http.Cookie
import io.vaxcer.web.http.HttpResponse
import io.vaxcer.web.http.HttpStatus
import kotlin.time.Duration.Companion.ZERO
import radio.AppProperties
import radio.LoginRequest
import radio.MeDto
import radio.channel.Channels

@Controller
class AuthController(
    private val users: Users,
    private val sessions: Sessions,
    private val channels: Channels,
    private val app: AppProperties,
) {
    @PostMapping("/auth/login")
    @RateLimit(requests = 10, windowSeconds = 60)
    suspend fun login(@RequestBody request: LoginRequest): HttpResponse {
        val user = users.credentials(request.loginId)
        // Hash even when the user is unknown, so response time does not reveal which login IDs exist.
        if (user == null) hashPassword(request.password)
        if (user == null || !verifyPassword(request.password, user.passwordHash)) {
            throw ResponseStatusException(HttpStatus.UNAUTHORIZED, "아이디 또는 비밀번호가 맞지 않습니다")
        }
        return HttpResponse.noContent()
            .withCookie(Cookie(SESSION_COOKIE, sessions.create(user.id), maxAge = SESSION_LIFETIME, secure = true))
    }

    @PostMapping("/auth/logout")
    suspend fun logout(@CookieValue(SESSION_COOKIE) token: String): HttpResponse {
        sessions.delete(token)
        return HttpResponse.noContent().withCookie(Cookie(SESSION_COOKIE, "", maxAge = ZERO, secure = true))
    }

    @GetMapping("/me")
    suspend fun me(): MeDto {
        val user = currentUser()
        return MeDto(
            user.id,
            user.name,
            user.role,
            channels.of(user.id),
            app.vapid.publicKey.takeIf { app.vapid.configured },
        )
    }
}
