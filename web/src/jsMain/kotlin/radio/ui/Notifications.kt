package radio.ui

import kotlinx.browser.window
import kotlinx.coroutines.await
import radio.Api
import radio.live.PushManager
import radio.live.base64UrlBytes
import radio.live.jso
import kotlin.js.Promise

enum class PushState { UNSUPPORTED, NEEDS_HOME_SCREEN, OFF, BLOCKED, ON }

/** Web Push for channels this browser is not connected to. */
object Notifications {
    private val container: dynamic = window.navigator.asDynamic().serviceWorker
    private val supported get() = container != null && window.asDynamic().PushManager != null

    suspend fun state(): PushState = when {
        !supported -> if (isIos()) PushState.NEEDS_HOME_SCREEN else PushState.UNSUPPORTED
        window.asDynamic().Notification.permission == "denied" -> PushState.BLOCKED
        manager().getSubscription().await() != null -> PushState.ON
        else -> PushState.OFF
    }

    /** Must run from a click. */
    suspend fun enable(vapidPublicKey: String): PushState {
        val permission = window.asDynamic().Notification.requestPermission().unsafeCast<Promise<String>>().await()
        if (permission != "granted") return state()
        val options = jso { userVisibleOnly = true; applicationServerKey = base64UrlBytes(vapidPublicKey) }
        Api.subscribePush(manager().subscribe(options).await().endpoint)
        return PushState.ON
    }

    suspend fun disable() {
        if (!supported) return
        val subscription = manager().getSubscription().await() ?: return
        Api.unsubscribePush(subscription.endpoint)
        subscription.unsubscribe().await()
    }

    private suspend fun manager(): PushManager {
        container.register("sw.js").unsafeCast<Promise<Any>>().await()
        return container.ready.unsafeCast<Promise<dynamic>>().await().pushManager.unsafeCast<PushManager>()
    }

    private fun isIos() = Regex("iPhone|iPad|iPod").containsMatchIn(window.navigator.userAgent)
}
