package com.kyuri.vault.internal.keys

import com.kyuri.vault.internal.keystore.KeystoreOutcome
import com.kyuri.vault.internal.keystore.MacComputer
import java.security.MessageDigest

/**
 * The attempts integrity MAC of `vault.keys` (design D3): HMAC-SHA256 under the Keystore key
 * `kyuri_vault_attempts_v1`, over [KeysFileCodec.macInput].
 *
 * A mismatch is a normal answer, `Success(false)` (the maximum wait applies, design D8); only a Keystore failure
 * is a failure, so a key that cannot be used is never mistaken for a tampered file.
 */
internal class AttemptsMac(private val key: MacComputer) {
    /** The MAC of [record]'s attempts fields; the record's own `attemptsMac` is ignored. */
    suspend fun sign(record: KeysFileRecord): KeystoreOutcome<ByteArray> = key.compute(KeysFileCodec.macInput(record))

    /** [record] with a freshly computed `attemptsMac`. */
    suspend fun seal(record: KeysFileRecord): KeystoreOutcome<KeysFileRecord> =
        when (val mac = sign(record)) {
            is KeystoreOutcome.Success ->
                try {
                    KeystoreOutcome.Success(record.copy(attemptsMac = mac.value))
                } finally {
                    mac.value.fill(0)
                }
            KeystoreOutcome.DeviceLocked -> KeystoreOutcome.DeviceLocked
            is KeystoreOutcome.Failure -> mac
        }

    /** Whether [record]'s `attemptsMac` matches its fields, compared in constant time. */
    suspend fun verify(record: KeysFileRecord): KeystoreOutcome<Boolean> =
        when (val expected = sign(record)) {
            is KeystoreOutcome.Success ->
                try {
                    KeystoreOutcome.Success(MessageDigest.isEqual(expected.value, record.attemptsMac))
                } finally {
                    expected.value.fill(0)
                }
            KeystoreOutcome.DeviceLocked -> KeystoreOutcome.DeviceLocked
            is KeystoreOutcome.Failure -> expected
        }
}
