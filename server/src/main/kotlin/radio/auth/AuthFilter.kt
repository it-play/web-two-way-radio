package radio.auth

import io.vaxcer.core.Component
import io.vaxcer.runtime.currentRequestContext
import io.vaxcer.web.error.ResponseStatusException
import io.vaxcer.web.filter.FilterChain
import io.vaxcer.web.filter.WebFilter
import io.vaxcer.web.http.HttpMethod
import io.vaxcer.web.http.HttpRequest
import io.vaxcer.web.http.HttpResponse
import io.vaxcer.web.http.HttpStatus
import io.vaxcer.web.mvc.HandlerChain
import io.vaxcer.web.mvc.HandlerInfo
import io.vaxcer.web.mvc.HandlerInterceptor
import radio.AppProperties
import radio.Role

private val PUBLIC_PATHS = setOf("/auth/login", "/health")
private val SAFE_METHODS = setOf(HttpMethod.GET, HttpMethod.HEAD, HttpMethod.OPTIONS)

/** Every path needs a session unless it is listed in [PUBLIC_PATHS]. */
@Component
class AuthFilter(
    private val sessions: Sessions,
    private val tickets: Tickets,
    private val app: AppProperties,
) : WebFilter {
    override suspend fun filter(request: HttpRequest, chain: FilterChain): HttpResponse {
        // CORS does not cover WebSocket upgrades, so they need the same check as requests that change something.
        val webSocket = request.headers["Upgrade"]?.contains("websocket", ignoreCase = true) == true
        val changesState = request.method !in SAFE_METHODS || webSocket
        if (changesState && request.headers["Origin"] != app.webOrigin) {
            return HttpResponse.text("Origin not allowed", HttpStatus.FORBIDDEN)
        }
        if (request.path !in PUBLIC_PATHS) {
            val session = if (webSocket) request.queryParameter("ticket")?.let(tickets::take) else request.cookies[SESSION_COOKIE]
            currentRequestContext()["user"] = session?.let { sessions.find(it) }
                ?: return HttpResponse.text("Sign in required", HttpStatus.UNAUTHORIZED)
        }
        return chain.proceed(request)
    }
}

suspend fun currentUser() = currentRequestContext()["user"] as SessionUser

annotation class AdminOnly

@Component
class AdminInterceptor : HandlerInterceptor {
    override fun appliesTo(handler: HandlerInfo) = handler.findAnnotation<AdminOnly>() != null

    override suspend fun intercept(request: HttpRequest, handler: HandlerInfo, chain: HandlerChain): HttpResponse {
        if (currentUser().role != Role.ADMIN) throw ResponseStatusException(HttpStatus.FORBIDDEN, "Admin only")
        return chain.proceed(request)
    }
}
