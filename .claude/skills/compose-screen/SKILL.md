---
name: compose-screen
description: How to build a Jetpack Compose screen in Kyuri Vault's :app — Hilt ViewModel with immutable UI state, stateless screen composable, Spanish/English string resources, FLAG_SECURE on every window, secret text fields, accessibility, lock handling, UI tests and the Figma page to follow. Use it when creating or changing any screen, dialog or bottom sheet in :app, or reviewing such a change.
---

# Building a Compose screen

## 0. Before writing code

- Find the OpenSpec requirement and scenarios the screen covers (`openspec/specs/`) and the user story in `docs/product/oss-user-stories.md` (app task part).
- Open the Figma page for the screen (Spanish page names): PIN, "PIN - Estados", "Bóveda", "Registro", "Detalle", "Edición", "Generador", "Seguridad", "Seguridad - Flujos". Known gaps: the regenerate icon has no prototype link to the Generator; the passphrase slider must go from 4 to 8 words (Figma shows 3 to 8).
- List the SDK calls the screen needs. If something is missing from the public API, stop: that is an SDK change (skill `sdk-api-change`), not app code.

## 1. Structure

```
app/src/main/kotlin/com/kyuri/vault/app/<feature>/
  <Feature>UiState.kt      // immutable state
  <Feature>ViewModel.kt    // @HiltViewModel, no Context
  <Feature>Screen.kt       // <Feature>Route (stateful) + <Feature>Screen (stateless)
```

```kotlin
@Immutable
data class UnlockUiState(
    val digits: List<Int> = emptyList(),     // keypad layout from the SDK
    val enteredCount: Int = 0,               // dots only, never the digits
    val error: UnlockError? = null,          // mapped to a @StringRes in the UI
    val lockoutRemaining: Duration? = null,
)

@HiltViewModel
class UnlockViewModel @Inject constructor(private val vault: KyuriVault) : ViewModel() {
    private val _state = MutableStateFlow(UnlockUiState())
    val state: StateFlow<UnlockUiState> = _state.asStateFlow()

    fun onDigit(digit: Int) { /* append to PinInput, update enteredCount */ }
    fun onConfirm() = viewModelScope.launch { /* vault.session.unlockWithPin(pin) */ }

    override fun onCleared() { pin.close() }    // every SecretValue / PinInput is closed
}

@Composable
fun UnlockRoute(viewModel: UnlockViewModel = hiltViewModel()) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    UnlockScreen(state = state, onDigit = viewModel::onDigit, onConfirm = viewModel::onConfirm)
}

@Composable
fun UnlockScreen(state: UnlockUiState, onDigit: (Int) -> Unit, onConfirm: () -> Unit, modifier: Modifier = Modifier)
```

Rules:
- The ViewModel holds no `Context`, `Resources` or `View`; errors are typed and the UI maps them to `@StringRes`.
- The stateless screen receives only state and lambdas; it is what previews and UI tests drive.
- The ViewModel observes `vault.state`; when it becomes `Locked`, it closes every open `SecretValue`, `PinInput`, `EntryDraft` and `RevealedSecret` and discards unsaved form data (RF-05).
- Navigation follows `vault.state`; screens do not decide security:

  | State | Screen |
  |---|---|
  | `Initializing` | Neutral splash, no text and no actions |
  | `NotCreated` | Creation |
  | `Locked` | Keypad |
  | `Unlocked` | Tabs (Vault, Generator, Security) |
  | `Unrecoverable` | Explanation, then destructive `setup.resetUnrecoverable` with the typed confirmation `"BORRAR"` ("DELETE"), then restore a backup or start empty |

  The `when` over `VaultState` is exhaustive (no `else`), so a new state fails compilation instead of falling through.

## 2. Strings

- Every visible text, `contentDescription` and plural is a resource: Spanish in `values/strings.xml`, English in `values-en/strings.xml`. Lint fails on a missing translation.
- Name keys by screen: `unlock_wrong_pin`, `vault_empty_title`. Use placeholders (`%1$d`) and `plurals`, never concatenation.

## 3. Security on screen

- `FLAG_SECURE` is set once on `MainActivity` before `setContent`. Dialogs, bottom sheets and popups keep `securePolicy = SecureFlagPolicy.Inherit` (the default) or `SecureOn`; never `SecureOff`.
- Secret input fields use `SecureTextField`/`OutlinedSecureTextField` (or `BasicSecureTextField`) with a `TextFieldState`, `KeyboardOptions(keyboardType = KeyboardType.Password, autoCorrectEnabled = false)`. Clear the state (`clearText()`) when the value has been handed to the SDK as `SecretValue` and when the vault locks. Compose holds the text as a `CharSequence` the app cannot zero: keep its lifetime short.
- Revealed secrets are shown in monospace with the countdown from the SDK; never copied into a `String` held by the ViewModel.
- Forward user activity to the SDK: `MainActivity.onUserInteraction()` calls `vault.session.onUserInteraction()`; text fields also call it on change, because IME input does not go through `onUserInteraction`.
- No secret in `Log`, `rememberSaveable` or `SavedStateHandle`.

## 4. Accessibility

- Icon buttons have a `contentDescription` from resources; decorative images use `null`.
- Touch targets ≥ 48 dp (`Modifier.minimumInteractiveComponentSize()`); contrast ≥ 4.5:1.
- Masked secrets: `Modifier.semantics { contentDescription = hiddenLabel }` reading "oculto" ("hidden"), never the characters.
- Keypad: if TalkBack is on, request `KeypadMode.FIXED` (RNF-23); each key has a label; ✓ and ⌫ have descriptions.
- Countdowns and errors are announced with `liveRegion = LiveRegionMode.Polite`.

## 5. Tests

| Test | Where | Checks |
|---|---|---|
| ViewModel | `app/src/test` (JUnit 5, `runTest`, fake `KyuriVault`) | State for every SDK result, including errors and lockout; secrets closed on lock and on `onCleared` |
| Screen | `app/src/androidTest` (`createComposeRule`, stateless screen) | Texts from resources, enabled/disabled states, error messages, semantics (`contentDescription`, "oculto") |
| Window | `app/src/androidTest` | `FLAG_SECURE` on the activity window and on dialogs/sheets the screen opens |

Cover the error cases and limits from the spec scenarios, not just the happy path. Use virtual time for countdowns (skill `kotlin-coroutines`).

## 6. Done when

- [ ] Matches the Figma page; deviations listed in the task report.
- [ ] Strings in `values/` and `values-en/`; Lint green.
- [ ] TalkBack pass done manually on an emulator, and semantics asserted in tests.
- [ ] `./gradlew :app:testDebugUnitTest :app:lint detektMain detektTest` green; `:app:connectedDebugAndroidTest` when an emulator is available.
