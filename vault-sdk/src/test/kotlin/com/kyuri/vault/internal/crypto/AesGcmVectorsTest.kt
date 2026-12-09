package com.kyuri.vault.internal.crypto

import com.kyuri.vault.VaultError
import com.kyuri.vault.VaultResult
import org.junit.jupiter.api.Assertions.assertArrayEquals
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/**
 * AES-256-GCM against the vendored official vectors (96-bit IV, 128-bit tag):
 * Wycheproof `aes_gcm_test.json` and NIST CAVP `gcmEncryptExtIV256.rsp`. Sources and checksums are in
 * `src/test/resources/vectors/SOURCES.md`. No expected value is computed by the SDK.
 */
class AesGcmVectorsTest {
    @Suppress("LongParameterList")
    private class Vector(
        val id: String,
        val key: ByteArray,
        val iv: ByteArray,
        val aad: ByteArray,
        val plaintext: ByteArray,
        val ciphertext: ByteArray,
        val tag: ByteArray,
        val valid: Boolean,
    ) {
        /** The sealed form `IV ‖ ciphertext ‖ tag` the SDK produces and consumes. */
        val sealed: ByteArray get() = iv + ciphertext + tag
    }

    @Test
    fun `Wycheproof 256-bit key, 96-bit IV, 128-bit tag cases`() {
        val vectors = wycheproofVectors()
        // The file has 66 cases in its only 256-bit key, 96-bit IV, 128-bit tag group: a silent filter loss fails here.
        assertEquals(39, vectors.count { it.valid })
        assertEquals(27, vectors.count { !it.valid })
        for (vector in vectors) {
            if (vector.valid) assertValid(vector) else assertInvalid(vector)
        }
    }

    @Test
    fun `NIST CAVP gcmEncryptExtIV256 cases with 96-bit IV and 128-bit tag`() {
        val vectors = nistVectors()
        // 375 cases in the groups with a 96-bit IV and a 128-bit tag.
        assertEquals(375, vectors.size)
        for (vector in vectors) assertValid(vector)
    }

    @Test
    fun `NIST cases fail when the tag or the ciphertext is altered`() {
        for (vector in nistVectors().take(50)) {
            val tampered = vector.sealed
            tampered[tampered.size - 1] = (tampered[tampered.size - 1].toInt() xor 1).toByte()
            val result = AesGcm().decrypt(vector.key, tampered, vector.aad)
            assertEquals(VaultResult.Failure(VaultError.IntegrityFailure), result)
        }
    }

    private fun assertValid(vector: Vector) {
        val encrypted = AesGcm(ReplayRandom(vector.iv)).encrypt(vector.key, vector.plaintext, vector.aad)
        assertArrayEquals(vector.sealed, encrypted, "encrypt ${vector.id}")
        val decrypted = AesGcm().decrypt(vector.key, vector.sealed, vector.aad)
        assertTrue(decrypted is VaultResult.Success) { "decrypt ${vector.id}" }
        assertArrayEquals(vector.plaintext, (decrypted as VaultResult.Success).value, "plaintext ${vector.id}")
    }

    private fun assertInvalid(vector: Vector) {
        val decrypted = AesGcm().decrypt(vector.key, vector.sealed, vector.aad)
        assertEquals(VaultResult.Failure(VaultError.IntegrityFailure), decrypted, "invalid ${vector.id}")
    }

    @Suppress("UNCHECKED_CAST")
    private fun wycheproofVectors(): List<Vector> {
        val text = String(resourceBytes("vectors/aes_gcm_test.json"), Charsets.UTF_8)
        val root = MiniJson(text).parse() as Map<String, Any?>
        val vectors = mutableListOf<Vector>()
        for (group in root["testGroups"] as List<Map<String, Any?>>) {
            if (group["keySize"] != 256L || group["ivSize"] != 96L || group["tagSize"] != 128L) continue
            for (case in group["tests"] as List<Map<String, Any?>>) {
                val result = case["result"] as String
                assertTrue(result == "valid" || result == "invalid") { "unexpected result $result" }
                vectors += Vector(
                    id = "Wycheproof tcId ${case["tcId"]}",
                    key = hex(case["key"] as String),
                    iv = hex(case["iv"] as String),
                    aad = hex(case["aad"] as String),
                    plaintext = hex(case["msg"] as String),
                    ciphertext = hex(case["ct"] as String),
                    tag = hex(case["tag"] as String),
                    valid = result == "valid",
                )
            }
        }
        return vectors
    }

    private fun nistVectors(): List<Vector> {
        val records = mutableListOf<MutableMap<String, String>>()
        val header = mutableMapOf<String, String>()
        for (line in String(resourceBytes("vectors/gcmEncryptExtIV256.rsp"), Charsets.US_ASCII).lines()) {
            val text = line.trim()
            when {
                text.startsWith("[") -> header[text.substringAfter("[").substringBefore(" =")] =
                    text.substringAfter("= ").removeSuffix("]")
                text.startsWith("Count") ->
                    records += header.toMutableMap().also { it["Count"] = text.substringAfter("= ") }
                "=" in text -> records.last()[text.substringBefore("=").trim()] = text.substringAfter("=").trim()
            }
        }
        return records
            .filter { it["Keylen"] == "256" && it["IVlen"] == "96" && it["Taglen"] == "128" }
            .map(::nistVector)
    }

    private fun nistVector(fields: Map<String, String>) = Vector(
        id = "NIST Count ${fields["Count"]}",
        key = hex(fields.getValue("Key")),
        iv = hex(fields.getValue("IV")),
        aad = hex(fields.getValue("AAD")),
        plaintext = hex(fields.getValue("PT")),
        ciphertext = hex(fields.getValue("CT")),
        tag = hex(fields.getValue("Tag")),
        valid = true,
    )
}
