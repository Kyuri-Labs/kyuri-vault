package com.kyuri.vault

import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.io.File

/**
 * Contract of the `sdk-boundary` requirement "No key material in public signatures", checked on the versioned
 * ABI dump. `checkKotlinAbi` keeps the dump equal to the compiled API, so inspecting the dump inspects the API.
 */
class ApiContractTest {
    // Unit tests run with the module directory as working directory.
    private val dump = File("api/vault-sdk.api")

    private val forbidden =
        listOf(
            "[B" to "a ByteArray",
            "java/security/" to "java.security (keys and friends)",
            "javax/crypto/" to "javax.crypto (Cipher, Mac, SecretKey)",
            "argon2kt" to "argon2kt types",
            "net/zetetic" to "SQLCipher types",
            "androidx/sqlite" to "androidx.sqlite types",
            "androidx/room" to "Room types",
            "com/kyuri/vault/internal" to "internal SDK types (Room entities, DAOs and generated classes)",
        )

    @Test
    fun `the dump exists and lists the public types`() {
        assertTrue(dump.isFile, "ABI dump not found at ${dump.absolutePath}")
        val text = dump.readText()
        assertTrue("com/kyuri/vault/KyuriVault" in text)
        assertTrue("com/kyuri/vault/secrets/SecretValue" in text)
        listOf("setup/VaultSetup", "keypad/PinKeypad", "keypad/PinInput", "session/VaultSession")
            .forEach { assertTrue("com/kyuri/vault/$it" in text, "$it missing from the dump") }
        // Change entries-core: the public entries API.
        listOf(
            "entries/EntryRepository", "entries/EntryId", "entries/EntryDraft\$Login", "entries/EntryDraft\$Card",
            "entries/EntryDraft\$Wifi", "entries/EntryDraft\$Note", "entries/EntryDetail\$Card", "entries/SecretRef",
            "entries/ValidationReport", "VaultError\$Validation",
        ).forEach { assertTrue("com/kyuri/vault/$it" in text, "$it missing from the dump") }
    }

    @Test
    fun `no public signature mentions key material or crypto and database library types`() {
        val lines = dump.readLines()

        forbidden.forEach { (token, what) ->
            val offending = lines.filter { token in it }
            assertTrue(offending.isEmpty(), "Public API exposes $what: ${offending.joinToString()}")
        }
    }

    @Test
    fun `the guard itself detects a leaking signature`() {
        val leaking = "public final fun leak ()[B"

        assertTrue(forbidden.any { (token, _) -> token in leaking })
    }
}
