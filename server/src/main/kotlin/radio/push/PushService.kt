package radio.push

import io.vaxcer.core.Component
import io.vaxcer.data.DatabaseClient
import io.vaxcer.web.annotation.Controller
import io.vaxcer.web.annotation.DeleteMapping
import io.vaxcer.web.annotation.PutMapping
import io.vaxcer.web.annotation.RequestBody
import io.vaxcer.web.annotation.ResponseStatus
import io.vaxcer.web.client.WebClient
import io.vaxcer.web.error.ResponseStatusException
import io.vaxcer.web.http.HttpStatus
import java.net.URI
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import org.slf4j.LoggerFactory
import radio.AppProperties
import radio.PushSubscriptionRequest
import radio.auth.currentUser

@Component
class PushService(
    private val db: DatabaseClient,
    private val webClient: WebClient,
    app: AppProperties,
) : AutoCloseable {
    private val log = LoggerFactory.getLogger(javaClass)
    private val vapid = if (app.vapid.configured) Vapid(app.vapid) else null
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    /** Sends in the background so a slow push service does not delay the upload response. */
    fun notifyMembers(channelId: Long, except: Set<Long>) {
        if (vapid == null) return
        scope.launch {
            try {
                endpoints(channelId, except).forEach { launch { send(vapid, it, channelId) } }
            } catch (e: Exception) {
                log.warn("Reading push subscriptions failed", e)
            }
        }
    }

    suspend fun subscribe(userId: Long, endpoint: String) {
        db.sql(
            """
            INSERT INTO push_subscription (endpoint, user_id) VALUES (:endpoint, :userId)
            ON CONFLICT (endpoint) DO UPDATE SET user_id = excluded.user_id
            """,
        ).bind("endpoint", endpoint).bind("userId", userId).execute()
    }

    suspend fun unsubscribe(endpoint: String) {
        db.sql("DELETE FROM push_subscription WHERE endpoint = :endpoint").bind("endpoint", endpoint).execute()
    }

    private suspend fun endpoints(channelId: Long, except: Set<Long>): List<String> =
        db.sql(
            """
            SELECT p.endpoint FROM push_subscription p
            JOIN channel_member m ON m.user_id = p.user_id AND m.channel_id = :channelId
            JOIN app_user u ON u.id = p.user_id AND u.active
            WHERE p.user_id NOT IN (:except)
            """,
        ).bind("channelId", channelId).bind("except", except).mapTo<String>().list()

    // No body: the service worker asks this server for the content, so nothing needs to be encrypted.
    private suspend fun send(vapid: Vapid, endpoint: String, channelId: Long) {
        try {
            val response = webClient.post(endpoint)
                .header("Authorization", vapid.authorization(URI(endpoint)))
                .header("TTL", "3600")
                .header("Topic", "channel-$channelId")
                .exchange()
            when {
                response.status.code == 404 || response.status.code == 410 -> unsubscribe(endpoint)
                !response.isSuccess -> log.warn("Push service returned {}", response.status.code)
            }
        } catch (e: Exception) {
            log.warn("Sending a push notification failed", e)
        }
    }

    override fun close() = scope.cancel()
}

@Controller
class PushController(private val push: PushService) {
    @PutMapping("/push-subscriptions")
    @ResponseStatus(204)
    suspend fun subscribe(@RequestBody request: PushSubscriptionRequest) {
        if (!isPushEndpoint(request.endpoint)) {
            throw ResponseStatusException(HttpStatus.BAD_REQUEST, "지원하지 않는 푸시 주소입니다")
        }
        push.subscribe(currentUser().id, request.endpoint)
    }

    @DeleteMapping("/push-subscriptions")
    @ResponseStatus(204)
    suspend fun unsubscribe(@RequestBody request: PushSubscriptionRequest) = push.unsubscribe(request.endpoint)
}
