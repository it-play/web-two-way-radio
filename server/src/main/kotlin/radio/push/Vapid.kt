package radio.push

import java.math.BigInteger
import java.net.URI
import java.security.AlgorithmParameters
import java.security.KeyFactory
import java.security.Signature
import java.security.spec.ECGenParameterSpec
import java.security.spec.ECParameterSpec
import java.security.spec.ECPrivateKeySpec
import java.time.Instant
import java.util.Base64
import radio.AppProperties

private const val TOKEN_LIFETIME_SECONDS = 12 * 60 * 60

/** Builds the `Authorization` header that identifies this server to a push service (RFC 8292). */
class Vapid(private val config: AppProperties.Vapid) {
    private val base64 = Base64.getUrlEncoder().withoutPadding()
    private val privateKey = run {
        val curve = AlgorithmParameters.getInstance("EC").apply { init(ECGenParameterSpec("secp256r1")) }
            .getParameterSpec(ECParameterSpec::class.java)
        val secret = BigInteger(1, Base64.getUrlDecoder().decode(config.privateKey))
        KeyFactory.getInstance("EC").generatePrivate(ECPrivateKeySpec(secret, curve))
    }

    fun authorization(endpoint: URI): String {
        val expiresAt = Instant.now().epochSecond + TOKEN_LIFETIME_SECONDS
        val header = """{"typ":"JWT","alg":"ES256"}"""
        val claims = """{"aud":"${endpoint.scheme}://${endpoint.authority}","exp":$expiresAt,"sub":"${config.subject}"}"""
        val unsigned = "${base64.encodeToString(header.toByteArray())}.${base64.encodeToString(claims.toByteArray())}"
        val signature = Signature.getInstance("SHA256withECDSAinP1363Format").run {
            initSign(privateKey)
            update(unsigned.toByteArray())
            sign()
        }
        return "vapid t=$unsigned.${base64.encodeToString(signature)}, k=${config.publicKey}"
    }
}

private val PUSH_HOSTS = listOf(
    "fcm.googleapis.com",
    "push.services.mozilla.com",
    "push.apple.com",
    "notify.windows.com",
)

/** The endpoint comes from the client and the server calls it, so only real push services are allowed. */
fun isPushEndpoint(endpoint: String): Boolean {
    val uri = runCatching { URI(endpoint) }.getOrNull() ?: return false
    val host = uri.host ?: return false
    return uri.scheme == "https" && uri.port == -1 && uri.userInfo == null &&
        PUSH_HOSTS.any { host == it || host.endsWith(".$it") }
}
