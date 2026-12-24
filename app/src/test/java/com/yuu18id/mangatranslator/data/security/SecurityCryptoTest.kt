package com.yuu18id.mangatranslator.data.security

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SecurityCryptoTest {

    @Test
    fun testLegacyPlaintextReturnsUnmodified() {
        val legacyKey = "sk-proj-1234567890abcdef"
        val decrypted = SecurityCrypto.decrypt(legacyKey)
        assertEquals("Legacy plaintext without prefix must be returned unchanged", legacyKey, decrypted)
    }

    @Test
    fun testEmptyAndBlankStringsReturnEmpty() {
        assertEquals("", SecurityCrypto.encrypt(""))
        assertEquals("", SecurityCrypto.encrypt("   "))
        assertEquals("", SecurityCrypto.decrypt(""))
        assertEquals("", SecurityCrypto.decrypt("   "))

        val detailedEmpty = SecurityCrypto.encryptDetailed("")
        assertEquals("", detailedEmpty.result)
        assertTrue("Blank input should be marked valid without error", detailedEmpty.isEncrypted)
    }

    @Test
    fun testMalformedEncryptedPayloadReturnsEmpty() {
        val malformedPayload = "enc:v1:short"
        val result = SecurityCrypto.decrypt(malformedPayload)
        assertEquals("Malformed payload should return empty string to prevent sending invalid ciphertext", "", result)
    }

    @Test
    fun testIsEncryptedHelper() {
        assertTrue(SecurityCrypto.isEncrypted("enc:v1:testpayload"))
        assertFalse(SecurityCrypto.isEncrypted("plain-key-12345"))
        assertFalse(SecurityCrypto.isEncrypted(""))
        assertFalse(SecurityCrypto.isEncrypted("enc:v2:testpayload"))
    }

    @Test
    fun testEncryptDetailedFallbackInJvmEnvironment() {
        // In local JVM environment without AndroidKeyStore, encryptDetailed falls back to plainText with error logged
        val rawSecret = "my-secret-api-key"
        val result = SecurityCrypto.encryptDetailed(rawSecret)
        assertEquals(rawSecret, result.result)
        assertFalse("KeyStore is absent in local JVM tests, so isEncrypted must be false", result.isEncrypted)
        assertNotNull("Underlying error should be captured in result", result.error)
    }

    @Test
    fun testConcurrentEncryptionCallsThreadSafety() {
        // Verify multiple threads calling encryptDetailed concurrently do not crash or corrupt
        val threads = (1..8).map { id ->
            Thread {
                val secret = "key-for-thread-$id"
                val res = SecurityCrypto.encryptDetailed(secret)
                assertEquals(secret, res.result)
            }
        }
        threads.forEach { it.start() }
        threads.forEach { it.join() }
    }

    @Test
    fun testMinimumEncryptedPayloadLengthRequiresIvPlusGcmTag() {
        // 12-byte IV + 16-byte GCM auth tag = 28 bytes minimum
        assertFalse(SecurityCrypto.isValidPayloadLength(0))
        assertFalse(SecurityCrypto.isValidPayloadLength(12))
        assertFalse(SecurityCrypto.isValidPayloadLength(16))
        assertFalse(SecurityCrypto.isValidPayloadLength(27))
        assertTrue(SecurityCrypto.isValidPayloadLength(28))
        assertTrue(SecurityCrypto.isValidPayloadLength(64))
    }

    @Test
    fun testRecoverableKeyInvalidationDetection() {
        // Transient OEM KeyStore errors must NOT trigger destructive recreation of the shared key.
        assertFalse(SecurityCrypto.isRecoverableKeyInvalidation(java.security.InvalidKeyException("transient")))
        assertFalse(SecurityCrypto.isRecoverableKeyInvalidation(java.security.UnrecoverableKeyException("transient")))
        assertFalse(SecurityCrypto.isRecoverableKeyInvalidation(java.security.KeyStoreException("transient")))
        assertFalse(SecurityCrypto.isRecoverableKeyInvalidation(java.security.ProviderException("transient")))
        assertFalse(SecurityCrypto.isRecoverableKeyInvalidation(IllegalArgumentException("bad input")))
    }
}
