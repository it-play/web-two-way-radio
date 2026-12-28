package radio.auth

import java.security.MessageDigest
import java.security.SecureRandom
import java.util.Base64
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.PBEKeySpec
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

private const val ITERATIONS = 600_000
private val random = SecureRandom()

internal fun randomBytes(size: Int) = ByteArray(size).also(random::nextBytes)

/** Returns `iterations:salt:hash`, so the cost can be raised later without breaking stored passwords. */
suspend fun hashPassword(password: String): String {
    val salt = randomBytes(16)
    val hash = pbkdf2(password, salt, ITERATIONS)
    val base64 = Base64.getEncoder()
    return "$ITERATIONS:${base64.encodeToString(salt)}:${base64.encodeToString(hash)}"
}

suspend fun verifyPassword(password: String, stored: String): Boolean {
    val (iterations, salt, hash) = stored.split(":")
    val base64 = Base64.getDecoder()
    return MessageDigest.isEqual(pbkdf2(password, base64.decode(salt), iterations.toInt()), base64.decode(hash))
}

// CPU-bound for hundreds of milliseconds, so it must stay off the event loop.
private suspend fun pbkdf2(password: String, salt: ByteArray, iterations: Int): ByteArray =
    withContext(Dispatchers.Default) {
        SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256")
            .generateSecret(PBEKeySpec(password.toCharArray(), salt, iterations, 256)).encoded
    }
