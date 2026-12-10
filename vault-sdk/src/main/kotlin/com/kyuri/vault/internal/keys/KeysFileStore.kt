package com.kyuri.vault.internal.keys

import android.util.AtomicFile
import com.kyuri.vault.StorageProblem
import com.kyuri.vault.VaultError
import com.kyuri.vault.VaultResult
import com.kyuri.vault.internal.concurrency.VaultDispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileNotFoundException
import java.io.IOException

/** Result of reading `vault.keys` and, if needed, its recovery copy. */
internal sealed interface KeysFileLoad {
    /** A valid record. [fromRecoveryCopy] is true when the current file was unusable and `.prev` was read. */
    class Valid(val record: KeysFileRecord, val fromRecoveryCopy: Boolean) : KeysFileLoad {
        override fun toString(): String = "Valid(fromRecoveryCopy=$fromRecoveryCopy)"
    }

    /** Neither file exists: no vault. */
    data object Absent : KeysFileLoad

    /** Files exist and none can be read: the vault is `Unrecoverable(KEYS_FILE_CORRUPTED)`. */
    data object Unreadable : KeysFileLoad

    /** A read failed with an I/O error: transient, nothing is concluded about the content. */
    data object IoFailure : KeysFileLoad
}

/**
 * Reads and writes `vault.keys` and its recovery copy `vault.keys.prev` (design D2, `oss-local-database.md` §2.1).
 *
 * - **Write.** Every write goes through [AtomicFile] (new file, `fsync`, rename). Before it, the committed file is
 *   copied to `.prev`, also atomically, but only if it parses: a corrupt current file never replaces a good copy.
 *   An interrupted write leaves the previous content or the new complete content.
 * - **Read.** The current file; if it is missing or unreadable, `.prev`. A read of at most
 *   [KeysFileCodec.MAX_FILE_SIZE] bytes after checking the file length. An I/O error never falls back to `.prev`,
 *   so a transient error cannot silently roll the counter back.
 * - **Not thread-safe.** The vault `Mutex` serializes every call.
 *
 * All disk access runs on `dispatchers.io`. [beforeCommit] runs after the new bytes are written and before the
 * commit; it exists so an instrumented test can fail a write at that point. Production passes nothing.
 */
internal class KeysFileStore(
    private val keysFile: File,
    private val limits: KeysFileLimits,
    private val dispatchers: VaultDispatchers,
    private val beforeCommit: () -> Unit = {},
) : KeysStorage {
    private val prevFile = File(keysFile.path + PREV_SUFFIX)

    /** Reads the record, falling back to the recovery copy. */
    override suspend fun read(): KeysFileLoad =
        withContext(dispatchers.io) {
            val current = readOne(keysFile)
            if (current is FileRead.Parsed) {
                KeysFileLoad.Valid(current.record, fromRecoveryCopy = false)
            } else if (current is FileRead.Io) {
                KeysFileLoad.IoFailure
            } else {
                loadFromRecoveryCopy(currentExisted = current == FileRead.Corrupt)
            }
        }

    /**
     * Writes [record], keeping the previous valid content as `.prev`. `Failure(Storage(IO))` when the disk refuses;
     * on failure the previous content is intact.
     */
    override suspend fun write(record: KeysFileRecord): VaultResult<Unit> =
        withContext(dispatchers.io) {
            val bytes = KeysFileCodec.serialize(record, limits)
            try {
                keepRecoveryCopy()
                writeAtomically(keysFile, bytes)
                VaultResult.Success(Unit)
            } catch (_: IOException) {
                VaultResult.Failure(VaultError.Storage(StorageProblem.IO))
            }
        }

    /** Deletes the current file and the recovery copy, in that order. Missing files are fine. */
    override suspend fun delete(): VaultResult<Unit> =
        withContext(dispatchers.io) {
            AtomicFile(keysFile).delete()
            AtomicFile(prevFile).delete()
            if (keysFile.exists() || prevFile.exists()) {
                VaultResult.Failure(VaultError.Storage(StorageProblem.IO))
            } else {
                VaultResult.Success(Unit)
            }
        }

    /**
     * Whether either file exists (a leftover of a vault, valid or not), counting the platform's legacy
     * `<name>.bak` backup that an interrupted write on API 30 can leave in place of the file.
     */
    override suspend fun anyFileExists(): Boolean =
        withContext(dispatchers.io) {
            listOf(keysFile, prevFile).any { it.exists() || File(it.path + LEGACY_BACKUP_SUFFIX).exists() }
        }

    private fun loadFromRecoveryCopy(currentExisted: Boolean): KeysFileLoad =
        when (val previous = readOne(prevFile)) {
            is FileRead.Parsed -> KeysFileLoad.Valid(previous.record, fromRecoveryCopy = true)
            FileRead.Io -> KeysFileLoad.IoFailure
            FileRead.Corrupt -> KeysFileLoad.Unreadable
            FileRead.Missing -> if (currentExisted) KeysFileLoad.Unreadable else KeysFileLoad.Absent
        }

    /**
     * Copies the committed file to `.prev` when it is a valid record; skips it when absent or damaged. If the file
     * cannot be read at all the write is refused, so the new content never lands without a recovery copy.
     */
    private fun keepRecoveryCopy() {
        val current = readBytes(keysFile)
        if (current == RawRead.Io) throw IOException("the committed file cannot be read")
        if (current is RawRead.Bytes && KeysFileCodec.parse(current.bytes, limits) != null) {
            writeAtomically(prevFile, current.bytes)
        }
    }

    private fun writeAtomically(file: File, bytes: ByteArray) {
        val atomic = AtomicFile(file)
        val out = atomic.startWrite()
        var committed = false
        try {
            out.write(bytes)
            beforeCommit()
            atomic.finishWrite(out)
            committed = true
        } finally {
            if (!committed) atomic.failWrite(out)
        }
    }

    private fun readOne(file: File): FileRead =
        when (val raw = readBytes(file)) {
            RawRead.Missing -> FileRead.Missing
            RawRead.TooLarge -> FileRead.Corrupt
            RawRead.Io -> FileRead.Io
            is RawRead.Bytes -> KeysFileCodec.parse(raw.bytes, limits)?.let(FileRead::Parsed) ?: FileRead.Corrupt
        }

    /**
     * At most [KeysFileCodec.MAX_FILE_SIZE] bytes of [file]; the length is checked first.
     *
     * There is no `exists()` check before [AtomicFile.openRead]: on API 30 the platform writer renames the
     * committed file to `<name>.bak` before writing, and `openRead` restores that backup. A process that died in
     * between leaves only the backup, which must still read as the committed content.
     */
    private fun readBytes(file: File): RawRead {
        return try {
            AtomicFile(file).openRead().use { stream ->
                if (stream.channel.size() > KeysFileCodec.MAX_FILE_SIZE) return RawRead.TooLarge
                readBounded(stream, KeysFileCodec.MAX_FILE_SIZE)?.let(RawRead::Bytes) ?: RawRead.TooLarge
            }
        } catch (_: FileNotFoundException) {
            RawRead.Missing
        } catch (_: IOException) {
            RawRead.Io
        }
    }

    private sealed interface RawRead {
        data object Missing : RawRead

        data object TooLarge : RawRead

        data object Io : RawRead

        class Bytes(val bytes: ByteArray) : RawRead
    }

    private sealed interface FileRead {
        data object Missing : FileRead

        data object Corrupt : FileRead

        data object Io : FileRead

        class Parsed(val record: KeysFileRecord) : FileRead
    }

    private companion object {
        const val PREV_SUFFIX = ".prev"

        /** Backup name of the pre-API 31 `AtomicFile` writer; `openRead` and `delete` handle it on every level. */
        const val LEGACY_BACKUP_SUFFIX = ".bak"
    }
}
