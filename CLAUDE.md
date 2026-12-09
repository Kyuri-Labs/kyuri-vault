# Kyuri Vault — context for Claude Code

Secure vault for Android in Kotlin (Kyuri brand). OSS version first (GitHub, MIT, portfolio); the Store version comes later.

## Language policy
- **Inside this repository everything is in English:** documentation, `CLAUDE.md`, subagent definitions, OpenSpec specs and proposals, README, code comments, identifiers, commit messages and pull requests.
- **Outside the repository** (the rest of the `01-vault` working folder: `00-management`, `01-product`, `04-architecture`, etc.) everything stays in Spanish and must not be modified from this repo.
- **App UI is the exception:** Spanish is the primary language and English the second one, through string resources (`values/` in Spanish, `values-en/` in English). When docs quote a UI text, they keep the Spanish text in quotes followed by its English translation.
- **Conversation with the user is in Spanish.**

## Architecture
- `:vault-sdk` contains ALL security logic (keys, encryption, database, PIN, backup). `:app` is UI only (Compose, Hilt, navigation).
- The app never imports `com.kyuri.vault.internal.*` and declares no encryption, database or network dependencies.
- Strict `explicitApi()` in the SDK, plus the Kotlin Gradle plugin ABI validation (`checkKotlinAbi`).
- Root package `com.kyuri.vault`; app in `com.kyuri.vault.app`; minSdk 30, target/compile 37.

## Source of truth (read before coding)
- `openspec/specs/` — **normative reference for behavior**; when a document below disagrees with a spec, the spec wins and the document is corrected.
- `docs/product/oss-requirements.md` — RF/RNF (product context and origin).
- `docs/product/oss-user-stories.md` — HU-01..HU-24; each one separates the SDK task from the app task.
- `docs/product/traceability.md` — RF, RNF and HU mapped to the spec requirements that cover them.
- `docs/architecture/oss-sdk-api.md` — full catalog of the SDK public API.
- `docs/architecture/oss-local-database.md` — schema, key hierarchy, `vault.keys`, encrypted field format.
- `docs/architecture/oss-tech-stack.md` — versions, dependencies, CI, repo structure.
- `docs/architecture/multi-agent-workflow.md` — Opus/Haiku/Sonnet roles and change lifecycle.

## Closed decisions
- Unlock with a 6-digit PIN, own keypad with shuffled digits (SecureRandom, Fisher–Yates), confirmation with ✓. No long-password alternative.
- Hierarchy: PIN → Argon2id (64 MiB, 3 iter, p=1) + Keystore HMAC secret → KEK → Vault Key → HKDF for SQLCipher and for per-field encryption (AES-256-GCM, AAD `entry_id:column:ver`).
- Staggered wait after 5 failures; counter with a MAC in `vault.keys`; optional wipe after 10 failures (off by default).
- Exported backup with its own password (≥12 characters, never the PIN) and a more expensive Argon2id.
- Kotlin 2.4.21 (not 2.5.0 yet), Room 2.8.5 + `sqlcipher-android` (not Room 3), Hilt, argon2kt.
- Accepted and documented risk: a rooted/hooked device can extract the Keystore secret once and try PINs offline; only the cost of Argon2id slows it down.

## Design
Design lives in a private Figma file. Its pages keep their Spanish names: PIN, "PIN - Estados" (PIN - States), "Bóveda" (Vault), "Registro" (Register), "Detalle" (Detail), "Edición" (Edit), "Generador" (Generator), "Seguridad" (Security), "Seguridad - Flujos" (Security - Flows). Pending: prototype link from the regenerate icon to the Generator; the passphrase slider goes from 3 to 8 words in Figma and must be 4 to 8.

## Multi-agent workflow
Details in `docs/architecture/multi-agent-workflow.md`. This main session is the orchestrator (Opus): it analyzes, creates and approves OpenSpec proposals, breaks work down and reviews. The `reader` subagent (Haiku, read-only) explores and retrieves context. The `implementer` subagent (Sonnet) executes approved tasks. Nothing is implemented without an approved proposal, and cryptographic code is always reviewed by the orchestrator.

## Working rules
- Documentation as versioned Markdown in `docs/`; exhaustive catalogs; omit sections that do not apply.
- No secrets in logs, screenshots or commits (gitleaks in CI).
- Changes to the SDK public API require updating `docs/architecture/oss-sdk-api.md` and the `.api` file.
- Verify the catalog versions against the official pages before the first sync (KSP, Compose BOM, Navigation, MockK and serialization were left as "latest compatible").

## Commits and pull requests
- Messages in English, Conventional Commits style.
- No commit or pull request may contain `Co-Authored-By` trailers, "Generated with Claude Code" lines or session links. The only author is the user's git identity, with their GitHub noreply email.
- Never commit with a non-noreply email; stop and ask instead.
- Do not commit unless the user asks.
