package com.kyuri.vault.internal

import android.content.Context
import com.kyuri.vault.KyuriVault
import com.kyuri.vault.StorageProblem
import com.kyuri.vault.VaultConfig
import com.kyuri.vault.VaultError
import com.kyuri.vault.VaultResult
import com.kyuri.vault.VaultState
import com.kyuri.vault.entries.EntryRepository
import com.kyuri.vault.internal.concurrency.VaultClock
import com.kyuri.vault.internal.concurrency.VaultDispatchers
import com.kyuri.vault.internal.crypto.Argon2Kdf
import com.kyuri.vault.internal.crypto.KeyHierarchy
import com.kyuri.vault.internal.keys.AttemptsMac
import com.kyuri.vault.internal.keys.KeysFileLimits
import com.kyuri.vault.internal.keys.KeysFileStore
import com.kyuri.vault.internal.keys.KeysRecordHolder
import com.kyuri.vault.internal.keystore.DeviceSecretKey
import com.kyuri.vault.internal.lifecycle.AppLifecycle
import com.kyuri.vault.internal.lifecycle.ProcessAppLifecycle
import com.kyuri.vault.internal.keystore.KeystoreHmacKey
import com.kyuri.vault.internal.lockout.LockoutTimer
import com.kyuri.vault.internal.state.VaultStateMachine
import com.kyuri.vault.internal.storage.DatabaseOpener
import com.kyuri.vault.internal.storage.RoomDatabaseOpener
import com.kyuri.vault.internal.storage.SessionStorage
import com.kyuri.vault.internal.storage.VaultFiles
import com.kyuri.vault.keypad.PinKeypad
import com.kyuri.vault.session.VaultSession
import com.kyuri.vault.setup.VaultSetup
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.File

internal class DefaultKyuriVault(
    private val dispatchers: VaultDispatchers,
    clock: VaultClock,
    config: VaultConfig,
    private val lifecycle: AppLifecycle = AppLifecycle.None,
    // Resolved on `io` inside initialize(): building the paths can create directories.
    private val resources: () -> VaultResources,
) : KyuriVault {
    private val stateMachine = VaultStateMachine()

    // Process-lifetime scope owned by this single instance (see VaultInstanceHolder).
    private val vaultScope = CoroutineScope(SupervisorJob() + dispatchers.default)

    /**
     * The one process-wide vault lock (design D5): creation, unlock, reset, wipe, settings writes and the load take
     * it. The lockout checkpoints do not; they go through [KeysRecordHolder], which has its own lock.
     */
    internal val vaultMutex = Mutex()

    private val maxLockoutWaitMs = KeysFileLimits.from(config.policy).maxLockoutWaitMs

    private val timer = LockoutTimer(
        clock = clock,
        scope = vaultScope,
        persist = { remainingMs -> persistRemaining(remainingMs) },
        onEnded = ::onWaitEnded,
    )

    // Built on first use, which is always on `io` (initialize or ensureLoaded). A failed build is not cached.
    private val runtime: Runtime by lazy(LazyThreadSafetyMode.SYNCHRONIZED) { buildRuntime(config) }

    // Guarded by vaultMutex.
    private var needsReloadFlag = false

    /** True while the last load hit a transient error: the next operation retries it through [ensureLoaded]. */
    internal val needsReload: Boolean get() = needsReloadFlag

    override val state: StateFlow<VaultState> = stateMachine.state

    /** The running session and its epoch (design D7); creation starts the first one. */
    internal val sessions =
        SessionHost(vaultScope) { job, keyHolder ->
            SessionStorage(
                sessionJob = job,
                keyHolder = keyHolder,
                // `Unlocked` implies the runtime exists; the lambdas run on the first entry operation of the session.
                hierarchy = { runtime.setup.hierarchy },
                opener = { rawKey -> runtime.databaseOpener.open(rawKey) },
                scope = vaultScope,
                dispatchers = dispatchers,
                clock = clock,
            )
        }

    override val setup: VaultSetup =
        DefaultVaultSetup(
            vaultMutex = vaultMutex,
            ensureLoaded = ::ensureLoaded,
            machine = stateMachine,
            policy = config.policy,
            clock = clock,
            dispatchers = dispatchers,
            sessions = sessions,
            timer = timer,
            components = { runtime.setup },
        )

    private val inputs = OpenInputs()

    override val keypad: PinKeypad = DefaultPinKeypad(config.policy.pinLength, inputs = inputs)

    private val locker = VaultLocker(
        machine = stateMachine,
        sessions = sessions,
        timer = timer,
        policy = config.policy,
        inputs = inputs,
        components = { runtime.setup },
    )

    // Only read while `Unlocked`, when the runtime is built; with no record the policy default applies.
    private val autoLock = AutoLock(
        clock = clock,
        scope = vaultScope,
        dispatchers = dispatchers,
        machine = stateMachine,
        timer = timer,
        locker = locker,
        autoLock = { (runtime.holder.current?.autoLock ?: config.policy.defaultAutoLock).duration },
    )

    override val session: VaultSession =
        DefaultVaultSession(
            vaultMutex = vaultMutex,
            ensureLoaded = ::ensureLoaded,
            machine = stateMachine,
            policy = config.policy,
            dispatchers = dispatchers,
            sessions = sessions,
            timer = timer,
            locker = locker,
            autoLock = autoLock,
            components = { runtime.setup },
        )

    override val entries: EntryRepository = DefaultEntryRepository(sessions, state, dispatchers, clock)

    init {
        sessions.onStarted = autoLock::watch
        vaultScope.launch(dispatchers.io) { initialize() }
        // Android requires the observer to be added on the main thread. Only the registration runs there.
        vaultScope.launch(dispatchers.main) {
            lifecycle.register(onStart = autoLock::onStart, onStop = autoLock::onStop)
        }
    }

    /**
     * Sets `wipe_after_failures` (design D9). Internal in this change: the public toggle with re-authentication
     * arrives with `SecuritySettings`. Valid only in `Locked` or `Unlocked` (`InvalidState` otherwise); the record is
     * rewritten with its MAC re-sealed, so the next load does not read it as tampered.
     */
    internal suspend fun setWipeAfterFailures(enabled: Boolean): VaultResult<Unit> =
        vaultMutex.withLock {
            val loaded = ensureLoaded()
            val current = stateMachine.state.value
            when {
                loaded is VaultResult.Failure -> loaded
                current !is VaultState.Locked && current != VaultState.Unlocked ->
                    VaultResult.Failure(VaultError.InvalidState)
                else -> runtime.holder.update { it.copy(wipeAfterFailures = enabled) }
            }
        }

    /**
     * Makes sure the vault was loaded. The caller holds [vaultMutex]. Returns `Success` when no reload is pending or
     * the retry worked (read the new [state] afterwards), and `Failure(Storage(IO))` when the retry fails again;
     * nothing is destroyed either way.
     */
    internal suspend fun ensureLoaded(): VaultResult<Unit> {
        if (!needsReloadFlag) return VaultResult.Success(Unit)
        val resolved = withContext(dispatchers.io) { loadSafely() }
        needsReloadFlag = !resolved
        return if (resolved) VaultResult.Success(Unit) else VaultResult.Failure(VaultError.Storage(StorageProblem.IO))
    }

    private suspend fun initialize() {
        vaultMutex.withLock { needsReloadFlag = !loadSafely() }
    }

    /** Loads and applies the result. An unexpected exception is a transient error. `true` when resolved. */
    private suspend fun loadSafely(): Boolean =
        try {
            runtime.loader.load() == LoadStatus.RESOLVED
        } catch (e: CancellationException) {
            throw e
        } catch (@Suppress("TooGenericExceptionCaught", "SwallowedException") e: Exception) {
            // Never crash the process from vaultScope; the message is not inspected or logged.
            stateMachine.resolveLocked(null)
            false
        }

    /** Checkpoint of the running wait, called by the timer without the vault mutex. */
    private suspend fun persistRemaining(remainingMs: Long): Boolean {
        val clamped = minOf(remainingMs, maxLockoutWaitMs)
        return runtime.holder.update { it.copy(lockoutRemainingMs = clamped) } is VaultResult.Success
    }

    private fun onWaitEnded() {
        stateMachine.endWait()
        vaultScope.launch(dispatchers.io) { zeroStoredRemaining() }
    }

    // The remaining wait on disk becomes 0 unless a newer wait already started. Failure is harmless: a stale value
    // is at most one checkpoint interval and only lengthens the next wait after a restart.
    private suspend fun zeroStoredRemaining() {
        try {
            runtime.holder.update { if (timer.isWaiting) null else it.copy(lockoutRemainingMs = 0) }
        } catch (e: CancellationException) {
            throw e
        } catch (@Suppress("TooGenericExceptionCaught", "SwallowedException") e: Exception) {
            // See above.
        }
    }

    private fun buildRuntime(config: VaultConfig): Runtime {
        val device = resources()
        val attemptsMac = AttemptsMac(device.attemptsKey)
        val holder = KeysRecordHolder(device.keys, attemptsMac)
        val eraser =
            VaultEraser(
                device.keys,
                device.databaseFiles,
                device.pinKey,
                device.attemptsKey,
                holder,
                awaitStorageClosed = sessions::awaitStorageClosed,
            )
        val loader =
            VaultLoader(
                keys = device.keys,
                files = device.databaseFiles,
                pinKey = device.pinKey,
                attemptsKey = device.attemptsKey,
                eraser = eraser,
                attemptsMac = attemptsMac,
                holder = holder,
                timer = timer,
                machine = stateMachine,
                policy = config.policy,
            )
        val setup = SetupComponents(
            keys = device.keys,
            pinKey = device.pinKey,
            attemptsKey = device.attemptsKey,
            attemptsMac = attemptsMac,
            holder = holder,
            eraser = eraser,
            hierarchy = device.hierarchy,
            wrapper = device.wrapper,
        )
        return Runtime(holder, eraser, loader, setup, device.databaseOpener)
    }

    private class Runtime(
        val holder: KeysRecordHolder,
        val eraser: VaultEraser,
        val loader: VaultLoader,
        val setup: SetupComponents,
        val databaseOpener: DatabaseOpener,
    )

    internal companion object {
        fun create(applicationContext: Context, config: VaultConfig): DefaultKyuriVault =
            DefaultKyuriVault(
                dispatchers = VaultDispatchers.Platform,
                clock = VaultClock.System,
                config = config,
                lifecycle = ProcessAppLifecycle,
                resources = {
                    val dispatchers = VaultDispatchers.Platform
                    val pinKey = DeviceSecretKey(dispatchers)
                    VaultResources(
                        keys = KeysFileStore(
                            keysFile = File(applicationContext.noBackupFilesDir, "vault.keys"),
                            limits = KeysFileLimits.from(config.policy),
                            dispatchers = dispatchers,
                        ),
                        databaseFiles = VaultFiles(
                            databaseFile = applicationContext.getDatabasePath(config.databaseName),
                            dispatchers = dispatchers,
                        ),
                        pinKey = pinKey,
                        attemptsKey = KeystoreHmacKey(
                            alias = KeystoreHmacKey.ATTEMPTS_ALIAS,
                            unlockedDeviceRequired = false,
                            dispatchers = dispatchers,
                        ),
                        hierarchy = KeyHierarchy(Argon2Kdf(dispatchers), pinKey),
                        databaseOpener = RoomDatabaseOpener(
                            context = applicationContext,
                            file = applicationContext.getDatabasePath(config.databaseName),
                            dispatchers = dispatchers,
                        ),
                    )
                },
            )
    }
}
