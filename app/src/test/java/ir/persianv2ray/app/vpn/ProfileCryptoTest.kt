package ir.persianv2ray.app.vpn

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Base64
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey

class ProfileCryptoTest {
    private class InMemoryKeyProvider : ProfileKeyProvider {
        private val key = KeyGenerator.getInstance("AES").apply { init(256) }.generateKey()
        override fun getOrCreate(): SecretKey = key
    }

    @Test
    fun encryptedProfilesRoundTripWithoutStoringReadableCredentials() {
        val cipher = ProfileCipher(InMemoryKeyProvider())
        val plaintext = """[{"password":"sensitive-value","uuid":"test-uuid"}]"""

        val encrypted = cipher.encrypt(plaintext)

        assertTrue(encrypted.startsWith(ProfileCipher.PREFIX))
        assertFalse(encrypted.contains("sensitive-value"))
        assertFalse(encrypted.contains("test-uuid"))
        assertEquals(plaintext, cipher.decrypt(encrypted))
    }

    @Test
    fun encryptionUsesAUniqueInitializationVector() {
        val cipher = ProfileCipher(InMemoryKeyProvider())

        assertNotEquals(cipher.encrypt("same"), cipher.encrypt("same"))
    }

    @Test
    fun tamperedCiphertextIsRejected() {
        val cipher = ProfileCipher(InMemoryKeyProvider())
        val encrypted = cipher.encrypt("profile")
        val (iv, ciphertext) = encrypted.removePrefix(ProfileCipher.PREFIX).split(':', limit = 2)
        val ciphertextBytes = Base64.getDecoder().decode(ciphertext).apply {
            this[0] = (this[0].toInt() xor 1).toByte()
        }
        val tampered = "${ProfileCipher.PREFIX}$iv:${Base64.getEncoder().encodeToString(ciphertextBytes)}"

        assertFalse(runCatching { cipher.decrypt(tampered) }.isSuccess)
    }
}
