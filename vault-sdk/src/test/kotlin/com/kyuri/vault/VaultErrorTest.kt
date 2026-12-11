package com.kyuri.vault

import com.kyuri.vault.entries.ValidationReport
import com.kyuri.vault.setup.TrivialPinReason
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNotEquals
import org.junit.jupiter.api.Test

class VaultErrorTest {
    @Test
    fun `objects print only their name`() {
        assertEquals("Locked", VaultError.Locked.toString())
        assertEquals("AlreadyCreated", VaultError.AlreadyCreated.toString())
        assertEquals("AuthTokenInvalid", VaultError.AuthTokenInvalid.toString())
        assertEquals("PinMismatch", VaultError.PinMismatch.toString())
        assertEquals("UnrecoverableNotAcknowledged", VaultError.UnrecoverableNotAcknowledged.toString())
        assertEquals("NotFound", VaultError.NotFound.toString())
        assertEquals("KeyInvalidated", VaultError.KeyInvalidated.toString())
        assertEquals("IntegrityFailure", VaultError.IntegrityFailure.toString())
        assertEquals("BackupWrongPassword", VaultError.BackupWrongPassword.toString())
        assertEquals("BackupCorrupted", VaultError.BackupCorrupted.toString())
        assertEquals("ConfirmationMismatch", VaultError.ConfirmationMismatch.toString())
        assertEquals("InsufficientMemory", VaultError.InsufficientMemory.toString())
        assertEquals("InvalidState", VaultError.InvalidState.toString())
    }

    @Test
    fun `data classes print only their name and public fields`() {
        assertEquals("Storage(problem=DATABASE)", VaultError.Storage(StorageProblem.DATABASE).toString())
        assertEquals("Storage(problem=DISK_FULL)", VaultError.Storage(StorageProblem.DISK_FULL).toString())
        assertEquals("Storage(problem=IO)", VaultError.Storage(StorageProblem.IO).toString())
        assertEquals("WeakPin(reason=SEQUENCE)", VaultError.WeakPin(TrivialPinReason.SEQUENCE).toString())
        assertEquals("WeakPin(reason=null)", VaultError.WeakPin(null).toString())
        assertEquals("BackupUnsupportedVersion(version=7)", VaultError.BackupUnsupportedVersion(7).toString())
    }

    @Test
    fun `results print only their public fields`() {
        assertEquals("Failure(error=IntegrityFailure)", VaultResult.Failure(VaultError.IntegrityFailure).toString())
        assertEquals("Success(value=Unit)", VaultResult.Success(Unit).toString().replace("kotlin.Unit", "Unit"))
    }

    @Test
    fun `errors compare by value`() {
        assertEquals(VaultError.Storage(StorageProblem.IO), VaultError.Storage(StorageProblem.IO))
        assertNotEquals(VaultError.Storage(StorageProblem.IO), VaultError.Storage(StorageProblem.DATABASE))
        assertNotEquals(VaultError.BackupUnsupportedVersion(1), VaultError.BackupUnsupportedVersion(2))
    }

    @Test
    @Suppress("CyclomaticComplexMethod") // one branch per VaultError subtype is the point of the test
    fun `every error is reachable in an exhaustive when`() {
        val errors: List<VaultError> =
            listOf(
                VaultError.Locked,
                VaultError.AlreadyCreated,
                VaultError.AuthTokenInvalid,
                VaultError.PinMismatch,
                VaultError.WeakPin(null),
                VaultError.UnrecoverableNotAcknowledged,
                VaultError.Validation(ValidationReport(emptyList(), emptyList())),
                VaultError.NotFound,
                VaultError.KeyInvalidated,
                VaultError.IntegrityFailure,
                VaultError.Storage(StorageProblem.IO),
                VaultError.BackupWrongPassword,
                VaultError.BackupCorrupted,
                VaultError.BackupUnsupportedVersion(1),
                VaultError.ConfirmationMismatch,
                VaultError.InsufficientMemory,
                VaultError.InvalidState,
            )
        // The `when` has no else branch: adding a subtype breaks compilation here until it is handled.
        val names =
            errors.map { error ->
                when (error) {
                    VaultError.Locked -> "Locked"
                    VaultError.AlreadyCreated -> "AlreadyCreated"
                    VaultError.AuthTokenInvalid -> "AuthTokenInvalid"
                    VaultError.PinMismatch -> "PinMismatch"
                    is VaultError.WeakPin -> "WeakPin"
                    VaultError.UnrecoverableNotAcknowledged -> "UnrecoverableNotAcknowledged"
                    is VaultError.Validation -> "Validation"
                    VaultError.NotFound -> "NotFound"
                    VaultError.KeyInvalidated -> "KeyInvalidated"
                    VaultError.IntegrityFailure -> "IntegrityFailure"
                    is VaultError.Storage -> "Storage"
                    VaultError.BackupWrongPassword -> "BackupWrongPassword"
                    VaultError.BackupCorrupted -> "BackupCorrupted"
                    is VaultError.BackupUnsupportedVersion -> "BackupUnsupportedVersion"
                    VaultError.ConfirmationMismatch -> "ConfirmationMismatch"
                    VaultError.InsufficientMemory -> "InsufficientMemory"
                    VaultError.InvalidState -> "InvalidState"
                }
            }
        assertEquals(errors.size, names.toSet().size)
    }
}
