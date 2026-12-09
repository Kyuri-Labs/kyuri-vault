# Kyuri Vault

A secure password and secrets vault for Android, written in Kotlin. It is open source (MIT) and keeps all data on the device: the app requests no network access.

## Status

Foundation only. The repository currently contains the build, the quality gates and a walking skeleton (`KyuriVault.state` returning `VaultState.NotCreated` and an empty screen). There are no security features yet; do not store real secrets with it.

## Architecture

- `:vault-sdk` (`com.kyuri.vault`): all security logic (keys, encryption, database, PIN, backup). Its public API is small, enforced with strict `explicitApi()` and tracked in an ABI dump (`vault-sdk/api/vault-sdk.api`). Implementation lives in `com.kyuri.vault.internal`.
- `:app` (`com.kyuri.vault.app`): UI only (Compose, Hilt). It never imports `com.kyuri.vault.internal.*` and declares no crypto, database or network dependency; the build checks both, and also that the merged manifest has no `INTERNET` permission.
- `build-logic/`: convention plugins (`kyuri.android.library`, `kyuri.android.application`, `kyuri.quality`).

## Requirements

- JDK 17
- Android SDK with platform 37 (`ANDROID_HOME` set, or `sdk.dir` in `local.properties`)

## Build and verify

```sh
./gradlew :app:assembleDebug
./gradlew verifyLocal
```

`verifyLocal` runs every non-instrumented check of CI: `assembleDebug`, `testDebugUnitTest`, `lint`, `detektMain`, `detektTest` (detekt with type resolution), `checkForbiddenDependencies`, `checkNoInternetPermission` and `checkKotlinAbi`. Instrumented tests (`connectedDebugAndroidTest`) need an emulator or device.

## Documentation

- Product: [requirements](docs/product/oss-requirements.md), [user stories](docs/product/oss-user-stories.md), [traceability](docs/product/traceability.md)
- Architecture: [SDK API](docs/architecture/oss-sdk-api.md), [local database](docs/architecture/oss-local-database.md), [tech stack](docs/architecture/oss-tech-stack.md), [multi-agent workflow](docs/architecture/multi-agent-workflow.md)
- Specifications: [openspec/specs](openspec/specs)

See also [CONTRIBUTING.md](CONTRIBUTING.md) and [SECURITY.md](SECURITY.md).

## Links

- Repository: [https://github.com/Kyuri-Labs/kyuri-vault](https://github.com/Kyuri-Labs/kyuri-vault)
- Issues (bugs and feature requests, never vulnerabilities): [https://github.com/Kyuri-Labs/kyuri-vault/issues](https://github.com/Kyuri-Labs/kyuri-vault/issues)
- Report a vulnerability privately: [https://github.com/Kyuri-Labs/kyuri-vault/security/advisories/new](https://github.com/Kyuri-Labs/kyuri-vault/security/advisories/new)

## License

[MIT](LICENSE). Author: Kyuri Labs.
