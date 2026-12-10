package com.kyuri.vault.internal

import com.kyuri.vault.StorageProblem
import com.kyuri.vault.VaultConfig
import com.kyuri.vault.VaultError
import com.kyuri.vault.VaultResult
import com.kyuri.vault.internal.concurrency.VaultClock
import com.kyuri.vault.internal.crypto.Argon2Engine
import com.kyuri.vault.internal.crypto.Argon2Kdf
import com.kyuri.vault.internal.crypto.KeyHierarchy
import com.kyuri.vault.internal.crypto.VaultKeyWrapper
import com.kyuri.vault.internal.keystore.DeviceSecretProvider
import com.kyuri.vault.internal.lifecycle.AppLifecycle
import com.kyuri.vault.internal.keys.AttemptsMac
import com.kyuri.vault.internal.keys.KeysFileLoad
import com.kyuri.vault.internal.keys.KeysFileRecord
import com.kyuri.vault.internal.keys.KeysStorage
import com.kyuri.vault.internal.keys.sampleRecord
import com.kyuri.vault.internal.keystore.KeystoreOutcome
import com.kyuri.vault.internal.keystore.MacKeystoreKey
import com.kyuri.vault.internal.storage.VaultFiles
import com.kyuri.vault.policy.AutoLockTimeout
import com.kyuri.vault.policy.ClipboardTimeout
import com.kyuri.vault.policy.KdfParams
import java.nio.ByteBuffer
import java.security.SecureRandom
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.delay
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestCoroutineScheduler
import kotlinx.coroutines.test.TestScope
import java.io.File
import javax.crypto.Mac
import javax.crypto.spec.SecretKeySpec
import kotlin.time.Duration
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Instant

internal val StorageIo: VaultResult.Failure = VaultResult.Failure(VaultError.Storage(StorageProblem.IO))

/** Lifecycle seam driven by tests: [start] and [stop] play `ON_START` and `ON_STOP`. */
internal class FakeAppLifecycle : AppLifecycle {
    var registrations = 0
    private var onStart: () -> Unit = {}
    private var onStop: () -> Unit = {}

    override fun register(onStart: () -> Unit, onStop: () -> Unit) {
        registrations++
        this.onStart = onStart
        this.onStop = onStop
    }

    fun start() = onStart()

    fun stop() = onStop()
}

/** Monotonic clock that follows the virtual time of a test scheduler. */
@OptIn(ExperimentalCoroutinesApi::class)
internal class SchedulerClock(private val scheduler: TestCoroutineScheduler) : VaultClock {
    override fun elapsedRealtime(): Duration = scheduler.currentTime.milliseconds

    override fun now(): Instant = Instant.fromEpochMilliseconds(0)
}

/** In-memory `vault.keys` storage. [events] is shared with the fake keys so tests can check an order. */
internal class FakeKeysStorage(private val events: MutableList<String>) : KeysStorage {
    var load: KeysFileLoad = KeysFileLoad.Absent
    var filesExist: Boolean = false
    var readError: Throwable? = null
    var writeResult: VaultResult<Unit> = VaultResult.Success(Unit)
    var deleteResult: VaultResult<Unit> = VaultResult.Success(Unit)
    var writeDelayMs: Long = 0
    var deleteDelayMs: Long = 0
    var onDelete: () -> Unit = {}
    var onWritten: suspend () -> Unit = {}
    val written = mutableListOf<KeysFileRecord>()
    var reads = 0

    fun stored(record: KeysFileRecord, fromRecoveryCopy: Boolean = false) {
        load = KeysFileLoad.Valid(record, fromRecoveryCopy)
        filesExist = true
    }

    override suspend fun read(): KeysFileLoad {
        reads++
        readError?.let { throw it }
        return load
    }

    override suspend fun write(record: KeysFileRecord): VaultResult<Unit> {
        if (writeDelayMs > 0) delay(writeDelayMs)
        if (writeResult is VaultResult.Failure) return writeResult
        written += record
        stored(record)
        onWritten()
        return writeResult
    }

    override suspend fun delete(): VaultResult<Unit> {
        if (deleteDelayMs > 0) delay(deleteDelayMs)
        events += "keys.delete"
        onDelete()
        if (deleteResult is VaultResult.Success) {
            filesExist = false
            load = KeysFileLoad.Absent
        }
        return deleteResult
    }

    override suspend fun anyFileExists(): Boolean = filesExist
}

/** A Keystore key backed by a fixed HMAC key, with switches for each failure the loader must handle. */
internal class FakeMacKey(private val events: MutableList<String>, private val name: String) : MacKeystoreKey {
    var present: Boolean = true
    var existsResult: VaultResult<Boolean>? = null
    var computeFailure: KeystoreOutcome<ByteArray>? = null
    var deleteResult: VaultResult<Unit> = VaultResult.Success(Unit)
    var onDelete: () -> Unit = {}

    var createResult: VaultResult<Unit> = VaultResult.Success(Unit)
    var onCreate: suspend () -> Unit = {}
    var creates = 0

    override suspend fun create(): VaultResult<Unit> {
        creates++
        onCreate()
        if (createResult is VaultResult.Failure) return createResult
        present = true
        return VaultResult.Success(Unit)
    }

    override suspend fun exists(): VaultResult<Boolean> = existsResult ?: VaultResult.Success(present)

    override suspend fun delete(): VaultResult<Unit> {
        events += "$name.delete"
        onDelete()
        if (deleteResult is VaultResult.Success) present = false
        return deleteResult
    }

    override suspend fun compute(input: ByteArray): KeystoreOutcome<ByteArray> =
        computeFailure
            ?: if (present) {
                val mac = Mac.getInstance("HmacSHA256")
                mac.init(SecretKeySpec(ByteArray(32) { 7 }, "HmacSHA256"))
                KeystoreOutcome.Success(mac.doFinal(input))
            } else {
                KeystoreOutcome.Failure(VaultError.KeyInvalidated)
            }
}

/** Everything a vault test needs: fakes, real temp files for the database and a scheduler-driven clock. */
@OptIn(ExperimentalCoroutinesApi::class)
internal class VaultFixture(
    scope: TestScope,
    dir: File,
    private val config: VaultConfig = VaultConfig(),
    startVault: Boolean = true,
    clockOverride: VaultClock? = null,
) {
    val events = mutableListOf<String>()
    val keys = FakeKeysStorage(events)
    val pinKey = FakeMacKey(events, "pin")
    val attemptsKey = FakeMacKey(events, "attempts")
    val dispatchers = TestDispatchers(StandardTestDispatcher(scope.testScheduler))
    val clock: VaultClock = clockOverride ?: SchedulerClock(scope.testScheduler)
    val lifecycle = FakeAppLifecycle()
    val databaseFile = File(dir, "kyuri_vault.db")
    val walFile = File(dir, "kyuri_vault.db-wal")
    val shmFile = File(dir, "kyuri_vault.db-shm")
    var resourcesCalls = 0
    val deviceSecret = FakeDeviceSecret()
    val argon2 = FakeArgon2Engine()
    val random = RecordingRandom()
    val wrapper = SpyWrapper()
    val hierarchy = KeyHierarchy(Argon2Kdf(dispatchers, argon2), deviceSecret, random)

    /** The vault under test. It starts loading as soon as the scheduler runs. */
    val vault: DefaultKyuriVault by lazy {
        DefaultKyuriVault(
            dispatchers = dispatchers,
            clock = clock,
            config = config,
            lifecycle = lifecycle,
            resources = {
                resourcesCalls++
                VaultResources(keys, VaultFiles(databaseFile, dispatchers), pinKey, attemptsKey, hierarchy, wrapper)
            },
        )
    }

    init {
        if (startVault) vault
    }

    /** A valid record whose MAC the fake attempts key accepts. */
    @Suppress("LongParameterList") // one parameter per field a test may override on the fixed vault.keys record
    suspend fun sealed(
        failedAttempts: Int = 0,
        lockoutRemainingMs: Long = 0,
        lockoutStep: Int = 0,
        wipeAfterFailures: Boolean = false,
        autoLock: AutoLockTimeout = AutoLockTimeout.MINUTES_5,
        clipboardTimeout: ClipboardTimeout = ClipboardTimeout.SECONDS_60,
    ): KeysFileRecord {
        val record = sampleRecord().copy(
            failedAttempts = failedAttempts,
            lockoutRemainingMs = lockoutRemainingMs,
            lockoutStep = lockoutStep,
            wipeAfterFailures = wipeAfterFailures,
            autoLock = autoLock,
            clipboardTimeout = clipboardTimeout,
        )
        return (AttemptsMac(attemptsKey).seal(record) as KeystoreOutcome.Success).value
    }

    /** Whether the stored record's MAC matches its fields. */
    suspend fun macIsValid(record: KeysFileRecord): Boolean =
        (AttemptsMac(attemptsKey).verify(record) as KeystoreOutcome.Success).value

    fun createDatabaseFiles() {
        databaseFile.writeText("db")
        walFile.writeText("wal")
        shmFile.writeText("shm")
    }

    val anyDatabaseFile: Boolean get() = databaseFile.exists() || walFile.exists() || shmFile.exists()
}

/** Device secret of the PIN key: a fixed value, with a switch for each failure and a hook for cancellation tests. */
internal class FakeDeviceSecret : DeviceSecretProvider {
    var outcome: KeystoreOutcome<ByteArray>? = null
    var onCompute: suspend () -> Unit = {}
    var calls = 0
    val salts = mutableListOf<ByteArray>()
    val handedOut = mutableListOf<ByteArray>()

    override suspend fun compute(salt: ByteArray): KeystoreOutcome<ByteArray> {
        calls++
        salts += salt
        onCompute()
        return outcome ?: KeystoreOutcome.Success(ByteArray(32) { (it + 50).toByte() }.also { handedOut += it })
    }
}

/**
 * Native Argon2 replaced by SHA-256 over the password and the salt, so a different PIN gives a different hash (a
 * wrong PIN fails the GCM tag, as with the real thing). [failure] makes it throw and [onHash] runs inside the native
 * call; it can suspend nothing, but a test can block on a latch there.
 */
internal class FakeArgon2Engine : Argon2Engine {
    var failure: Throwable? = null
    var onHash: () -> Unit = {}
    var calls = 0
    val params = mutableListOf<KdfParams>()
    val passwords = mutableListOf<String>()

    override fun hash(password: ByteBuffer, salt: ByteBuffer, params: KdfParams, hashLength: Int): ByteBuffer {
        calls++
        this.params += params
        passwords += (0 until password.capacity()).map { password.get(it).toInt().toChar() }.joinToString("")
        onHash()
        failure?.let { throw it }
        val input = ByteArray(password.capacity() + salt.capacity())
        for (i in 0 until password.capacity()) input[i] = password.get(i)
        for (i in 0 until salt.capacity()) input[password.capacity() + i] = salt.get(i)
        val digest = java.security.MessageDigest.getInstance("SHA-256").digest(input)
        return ByteBuffer.allocateDirect(hashLength).also { out ->
            for (i in 0 until hashLength) out.put(i, digest[i % digest.size])
        }
    }
}

/** Deterministic random source that keeps every array it filled, so tests can check they were zeroed. */
internal class RecordingRandom : SecureRandom() {
    val filled = mutableListOf<ByteArray>()

    override fun nextBytes(bytes: ByteArray) {
        for (i in bytes.indices) bytes[i] = (i + 1 + filled.size).toByte()
        filled += bytes
    }
}

/** The real wrapper that also remembers the KEK and the wrapped value it saw. */
internal class SpyWrapper : VaultKeyWrapper() {
    val keks = mutableListOf<ByteArray>()
    val wrapped = mutableListOf<ByteArray>()
    var onWrap: () -> Unit = {}

    /** The KEK of every unwrap and the Vault Key it returned (a success only). */
    val unwrapKeks = mutableListOf<ByteArray>()
    val unwrapped = mutableListOf<ByteArray>()

    override fun wrap(kek: ByteArray, vaultKey: ByteArray): ByteArray {
        keks += kek
        onWrap()
        return super.wrap(kek, vaultKey).also { wrapped += it }
    }

    override fun unwrap(kek: ByteArray, wrapped: ByteArray): VaultResult<ByteArray> {
        unwrapKeks += kek
        return super.unwrap(kek, wrapped).also { if (it is VaultResult.Success) unwrapped += it.value }
    }
}
