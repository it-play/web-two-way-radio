package radio.auth

import io.vaxcer.core.Component
import java.util.Base64
import java.util.concurrent.ConcurrentHashMap
import kotlin.time.Duration.Companion.seconds
import kotlin.time.TimeMark
import kotlin.time.TimeSource

private val LIFETIME = 30.seconds

/**
 * The web page is on another site than this server, so browsers do not send the session cookie with its WebSocket.
 * A one-time ticket in the address stands in for the cookie, because an address can end up in logs.
 */
@Component
class Tickets {
    private class Ticket(val session: String, val expiresAt: TimeMark)

    private val tickets = ConcurrentHashMap<String, Ticket>()

    fun issue(session: String): String {
        tickets.values.removeIf { it.expiresAt.hasPassedNow() }
        val ticket = Base64.getUrlEncoder().withoutPadding().encodeToString(randomBytes(32))
        tickets[ticket] = Ticket(session, TimeSource.Monotonic.markNow() + LIFETIME)
        return ticket
    }

    /** Returns the session the ticket was issued to. A second call with the same ticket returns null. */
    fun take(ticket: String): String? = tickets.remove(ticket)?.takeUnless { it.expiresAt.hasPassedNow() }?.session
}
