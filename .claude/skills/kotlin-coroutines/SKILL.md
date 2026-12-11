---
name: kotlin-coroutines
description: Coroutine and Flow rules for Kyuri Vault with repo-specific examples — injected dispatchers, CPU-bound KDF/encryption with cooperative cancellation, Mutex for unlock and the attempt counter, the session-scoped auto-lock job, secret cleanup in finally, StateFlow for VaultState, and runTest with virtual time. Use it when writing or reviewing any suspend function, Flow, scope, timer or concurrency-sensitive code in :vault-sdk or a ViewModel, and when writing tests for timing behavior (auto-lock, lockout, reveal, clipboard).
---

# Kotlin coroutines in Kyuri Vault

## 1. Rules

1. **Structured concurrency.** Every coroutine has an owner that cancels it. Allowed scopes: `viewModelScope`, the SDK's process scope (`vaultScope`, owned by `DefaultKyuriVault`) and the session scope (child of `vaultScope`, created on unlock, cancelled on lock). Forbidden: `GlobalScope`, `runBlocking` in `main` sources, `CoroutineScope(Job())` stored in a field nobody cancels.
2. **Injected dispatchers.** Production code never names `Dispatchers.IO`/`Default`; it receives `VaultDispatchers`.
3. **Main-safety.** Every public `suspend` function of the SDK can be called from `Dispatchers.Main`. Non-suspend public functions do no disk, Keystore, database or KDF work.
4. **Where work runs.**

   | Work | Dispatcher |
   |---|---|
   | Argon2id, AES-GCM over large data, HKDF, password/passphrase generation, strength estimation | `default` |
   | `vault.keys` read/write, Keystore operations (key generation, `Cipher.init`, HMAC), SAF streams | `io` |
   | Room DAO `suspend`/`Flow` | Room's own executor (do not wrap) |
   | `ClipboardManager`, `ProcessLifecycleOwner` registration | Main (platform requirement) |

5. **Cancellation is not an error.** Never `catch (e: Exception)` around suspending code without rethrowing `CancellationException`. Never map it to `VaultResult`. Long CPU loops call `ensureActive()` between steps.
6. **Cleanup always runs.** Secret buffers are zeroed in `finally`; if cleanup needs to suspend, wrap it in `withContext(NonCancellable)`.
7. **Exposed state** is `StateFlow`/`Flow`, read-only; `MutableStateFlow` is private; updates use `update {}` (atomic), not `value = value.copy(...)`.
8. **No `suspend` returning `Flow`** and no `Flow` for one-shot results.

## 2. Injected dispatchers

```kotlin
// com.kyuri.vault.internal.concurrency
internal interface VaultDispatchers {
    val default: CoroutineDispatcher
    val io: CoroutineDispatcher

    companion object {
        val Platform: VaultDispatchers = object : VaultDispatchers {
            override val default = Dispatchers.Default
            override val io = Dispatchers.IO
        }
    }
}

internal class KeyDerivation(
    private val argon2: Argon2Engine,
    private val dispatchers: VaultDispatchers,
) {
    suspend fun deriveKek(pin: CharArray, salt: ByteArray, params: KdfParams): ByteArray =
        withContext(dispatchers.default) { /* ... */ }
}
```

Tests pass `StandardTestDispatcher(testScheduler)` for both members.

## 3. KDF and encryption on Default with cooperative cancellation

The Argon2id native call cannot be interrupted; check before and after it, and never run two KDFs at once (64–256 MiB each).

```kotlin
private val kdfPermit = Semaphore(1)

suspend fun deriveKek(pin: CharArray, salt: ByteArray, params: KdfParams, deviceSecret: ByteArray): ByteArray =
    kdfPermit.withPermit {
        withContext(dispatchers.default) {
            var pinSecret: ByteArray? = null
            try {
                ensureActive()
                pinSecret = argon2.hash(pin, salt, params)      // blocking native call
                ensureActive()
                hkdf(ikm = pinSecret + deviceSecret, info = KEK_PIN_INFO)
            } finally {
                pinSecret?.fill(0)
            }
        }
    }
```

Encrypting many fields (export, import) calls `ensureActive()` per entry.

## 4. Mutex for unlock and the attempt counter

Two taps on ✓, or a PIN re-authentication racing an unlock, must not read the same counter value. One `Mutex` guards every read-modify-write of `vault.keys` and every PIN verification. The counter is persisted **before** the PIN is checked.

```kotlin
private val authMutex = Mutex()

suspend fun unlockWithPin(pin: PinInput): UnlockResult = authMutex.withLock {
    val keys = keysFile.read()                                   // io
    lockout.check(keys, clock)?.let { return@withLock UnlockResult.LockedOut(it) }
    keysFile.write(keys.withFailedAttempt(clock))               // persist first (io, atomic)
    val vk = unwrapVaultKey(pin, keys) ?: return@withLock wrongPin(keys)
    keysFile.write(keys.withAttemptsReset())
    sessions.open(vk)                                            // state -> Unlocked
    UnlockResult.Success
}
```

`ReAuthenticator.withPin`, `SecuritySettings.changePin`, biometric enable/disable and `setWipeOnFailures` take the same `authMutex`.

## 5. Auto-lock: a Job tied to the session scope

`onUserInteraction()` is called on every touch, so it must be cheap: it stores a monotonic timestamp. One idle job per session checks it.

```kotlin
internal class IdleTimer(private val clock: VaultClock, private val timeout: () -> Duration) {
    private val lastInteraction = AtomicLong(0)

    fun touch() = lastInteraction.set(clock.elapsedRealtime().inWholeMilliseconds)

    fun start(sessionScope: CoroutineScope, onIdle: () -> Unit): Job = sessionScope.launch {
        touch()
        while (isActive) {
            val idleFor = clock.elapsedRealtime().inWholeMilliseconds - lastInteraction.get()
            val left = timeout().inWholeMilliseconds - idleFor
            if (left <= 0) { onIdle(); return@launch }
            delay(left)
        }
    }
}
```

`lock()` cancels the session scope, which cancels the idle job, open reveals and in-flight session work. When the app returns from background, the SDK also compares the monotonic time spent in background with the timeout, because a frozen process does not run `delay`.

## 6. Secret cleanup in finally, even when cancelled

```kotlin
suspend fun reveal(ref: SecretRef, token: AuthToken): VaultResult<RevealedSecret> {
    val blob = dao.readBlob(ref) ?: return VaultResult.Failure(VaultError.NotFound)
    var plain: CharArray? = null
    try {
        plain = withContext(dispatchers.default) { fieldCipher.decrypt(blob, aad(ref)) }
        return VaultResult.Success(revealed.open(SecretValue.wrap(plain)))   // wrap zeroes `plain`
    } catch (e: AEADBadTagException) {
        return VaultResult.Failure(VaultError.IntegrityFailure)
    } finally {
        plain?.fill('\u0000')
    }
}
```

Never `catch (e: Exception)` here: it would swallow `CancellationException`. If a generic catch is unavoidable, rethrow first: `catch (e: CancellationException) { throw e }`.

## 7. Flow and StateFlow

```kotlin
// Inside VaultStateMachine, the only writer of the state.
private val _state = MutableStateFlow<VaultState>(VaultState.Initializing)
override val state: StateFlow<VaultState> = _state.asStateFlow()

// Lists only exist while unlocked; on lock the flow switches away from the closed DB. A failure to open or read the
// database is a typed `Failure`, never an empty list.
override fun observeSummaries(query: EntryQuery): Flow<VaultResult<List<EntrySummary>>> =
    state.map { it is VaultState.Unlocked }
        .distinctUntilChanged()
        .flatMapLatest { unlocked -> if (unlocked) summaries(query) else flowOf(VaultResult.Success(emptyList())) }
```

ViewModels: `stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), initial)`; collect in Compose with `collectAsStateWithLifecycle()`.

## 8. Testing with virtual time

```kotlin
@Test
fun `locks after the idle timeout`() = runTest {
    val dispatcher = StandardTestDispatcher(testScheduler)
    val clock = TestVaultClock(testScheduler)            // elapsedRealtime = currentTime
    val vault = testVault(dispatchers = TestDispatchers(dispatcher), clock = clock)
    vault.unlockForTest()

    advanceTimeBy(59.seconds); runCurrent()
    assertEquals(VaultState.Unlocked, vault.state.value)

    advanceTimeBy(1.seconds); runCurrent()
    assertIs<VaultState.Locked>(vault.state.value)
}
```

Cover, with virtual time: auto-lock reset by `onUserInteraction`; lockout waits (30 s, 1, 5, 15 min, 1 h) and countdown emissions; reveal closing at 15 s; clipboard clearing at the timeout and **not** clearing when the clip changed (with focus); without focus, blind clearing only of a sensitive clip whose timer is still running, and a non-sensitive or expired clip left pending until the next focus; the initial `Initializing` → `NotCreated` transition (state is `Initializing` before the scheduler runs); `resetUnrecoverable` leading from `Unrecoverable` to `NotCreated`; two concurrent `unlockWithPin` calls counting two attempts; cancellation of `create`, `export` and `unlockWithPin` leaving no partial state and zeroed buffers. Use Turbine-style `test {}` or `backgroundScope.launch { flow.toList(list) }` to assert emissions.
