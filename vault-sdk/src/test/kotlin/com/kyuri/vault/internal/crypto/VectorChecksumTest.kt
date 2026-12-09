package com.kyuri.vault.internal.crypto

import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.security.MessageDigest

/** The vendored vector files must be byte-identical to what `SOURCES.md` records (spec: Vector provenance). */
class VectorChecksumTest {
    private val sources = String(resourceBytes("vectors/SOURCES.md"), Charsets.UTF_8)

    @Test
    fun `aes_gcm_test json matches the checksum in SOURCES`() = assertRecorded("aes_gcm_test.json")

    @Test
    fun `gcmEncryptExtIV256 rsp matches the checksum in SOURCES`() = assertRecorded("gcmEncryptExtIV256.rsp")

    private fun assertRecorded(fileName: String) {
        val actual = MessageDigest.getInstance("SHA-256").digest(resourceBytes("vectors/$fileName"))
            .joinToString("") { "%02x".format(it) }
        val section = sources.substringAfter("## $fileName").substringBefore("\n## ")
        assertTrue(section.contains("`$actual`")) { "SOURCES.md does not record SHA-256 $actual for $fileName" }
    }
}
