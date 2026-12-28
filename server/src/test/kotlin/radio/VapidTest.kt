package radio

import java.math.BigInteger
import java.net.URI
import java.security.KeyPairGenerator
import java.security.Signature
import java.security.interfaces.ECPrivateKey
import java.security.spec.ECGenParameterSpec
import java.util.Base64
import kotlin.test.Test
import kotlin.test.assertContains
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import radio.push.Vapid
import radio.push.isPushEndpoint

class VapidTest {
    @Test
    fun `token is signed for the push service`() {
        val pair = KeyPairGenerator.getInstance("EC").apply { initialize(ECGenParameterSpec("secp256r1")) }.generateKeyPair()
        val secret = (pair.private as ECPrivateKey).s.toFixedBytes()
        val vapid = Vapid(AppProperties.Vapid("public", Base64.getUrlEncoder().encodeToString(secret), "mailto:a@b.c"))

        val header = vapid.authorization(URI("https://fcm.googleapis.com/fcm/send/abc"))
        val token = header.removePrefix("vapid t=").substringBefore(",")
        val (head, claims, signature) = token.split(".")
        assertContains(Base64.getUrlDecoder().decode(claims).decodeToString(), "\"aud\":\"https://fcm.googleapis.com\"")
        val valid = Signature.getInstance("SHA256withECDSAinP1363Format").run {
            initVerify(pair.public)
            update("$head.$claims".toByteArray())
            verify(Base64.getUrlDecoder().decode(signature))
        }
        assertTrue(valid)
    }

    @Test
    fun `only push services are called`() {
        assertTrue(isPushEndpoint("https://fcm.googleapis.com/fcm/send/abc"))
        assertTrue(isPushEndpoint("https://web.push.apple.com/abc"))
        for (endpoint in listOf(
            "http://fcm.googleapis.com/x",
            "https://localhost/x",
            "https://169.254.169.254/latest",
            "https://evilpush.apple.com.evil.test/x",
            "https://notpush.apple.com/x",
            "https://fcm.googleapis.com@evil.test/x",
            "https://fcm.googleapis.com:8443/x",
            "not a url",
        )) {
            assertFalse(isPushEndpoint(endpoint), endpoint)
        }
    }

    private fun BigInteger.toFixedBytes() = toByteArray().let { bytes ->
        ByteArray(32).also { out ->
            val source = bytes.takeLast(32).toByteArray()
            source.copyInto(out, 32 - source.size)
        }
    }
}
