---
name: sdk-api-change
description: Step-by-step procedure for adding, changing or removing anything in the :vault-sdk public API (com.kyuri.vault and its public subpackages) — OpenSpec note, docs/architecture/oss-sdk-api.md, updateKotlinAbi dump, contract tests and review. Use it whenever a change touches a public declaration of the SDK or the vault-sdk.api dump, or when checkKotlinAbi fails.
---

# Changing the SDK public API

The public API is everything in `com.kyuri.vault` and its public subpackages that is not `internal`. Its binary shape is recorded in `vault-sdk/api/vault-sdk.api`; `checkKotlinAbi` (part of `check` and of the CI `api-check` job) fails on any difference.

## 1. Before coding (orchestrator)

1. The change must belong to an approved OpenSpec change. Its `proposal.md` has a section **Public API impact** listing every added, changed or removed declaration, and whether it is source- or binary-incompatible for the app.
2. API changes need user confirmation (workflow, step 4).
3. Check the design against the standards: `suspend` for anything that touches disk, Keystore, DB or KDF; `Flow`/`StateFlow` for values that change over time; typed results instead of exceptions; no `ByteArray`, `SecretKey`, `Cipher`, Room entity or internal type in signatures; secret-holding types are not `data class`es.

## 2. Implementation (implementer)

1. Write the declaration with explicit visibility and return types (`explicitApi()` strict) and KDoc stating threading (main-safe or not), ownership of `AutoCloseable` arguments and the errors it returns.
2. Keep implementation under `com.kyuri.vault.internal`; public types expose `internal constructor`s when the app must not build them.
3. Regenerate the dump: `./gradlew updateKotlinAbi`.
4. Review the dump diff: only the intended declarations changed; no internal or `@PublishedApi` type appeared by accident (watch `inline` functions and `data class` `componentN`/`copy`).
5. Update `docs/architecture/oss-sdk-api.md`:
   - the catalog section of the component (target API);
   - the **Implementation status** table (declaration, change that introduced it, notes);
   - section 6 if a new contract test is added.
6. Add or update contract tests (`vault-sdk/src/test`):
   - no type leaks (no forbidden types in public signatures);
   - safe `toString()` for any new secret-holding type;
   - single-use / expiry behavior for any new token-like type;
   - every new `sealed` result branch reachable by a test.
7. Update `openspec/specs/` delta and `docs/product/traceability.md` if the requirement mapping changes.
8. Update app call sites in the same change so `:app` compiles.

## 3. Verification

```
./gradlew updateKotlinAbi
./gradlew checkKotlinAbi :vault-sdk:testDebugUnitTest :vault-sdk:lint detektMain detektTest :app:assembleDebug
```

`checkKotlinAbi` must pass with the regenerated dump committed in the same change as the code and the documentation.

## 4. Review checklist (orchestrator)

- [ ] Dump diff matches the proposal's "Public API impact" exactly.
- [ ] `oss-sdk-api.md` catalog and implementation status updated.
- [ ] Contract tests added and green.
- [ ] Threading, ownership and errors documented in KDoc.
- [ ] No closed decision changed without user confirmation.
