# Contributing

Repository: [https://github.com/Kyuri-Labs/kyuri-vault](https://github.com/Kyuri-Labs/kyuri-vault). Report bugs and propose features in [issues](https://github.com/Kyuri-Labs/kyuri-vault/issues); report vulnerabilities only as described in [SECURITY.md](SECURITY.md).

## Prerequisites

- JDK 17
- Android SDK with platform 37 (`ANDROID_HOME` set, or `sdk.dir` in `local.properties`, which is not committed)
- [gitleaks](https://github.com/gitleaks/gitleaks/releases) 8.30.1 or newer on your `PATH`

## Enable the pre-commit hook

The hook scans staged changes for secrets:

```sh
git config core.hooksPath .githooks
```

Run it once per clone (it is a local git setting and is not committed). On Windows, run it from Git Bash. Without gitleaks installed the hook blocks the commit. Check it with `git config --get core.hooksPath`, which must print `.githooks`.

## Verify your change

```sh
./gradlew verifyLocal
```

This runs everything CI runs except the instrumented tests. See [README.md](README.md) for what it includes.

## Dependency verification

`gradle/verification-metadata.xml` holds the SHA-256 checksum of every dependency and Gradle plugin the build resolves. Gradle checks each download against it, so a tampered or unexpected artifact fails the build with "Dependency verification failed". Signature verification is off on purpose: many Android artifacts are not signed, and a partial keyring adds noise without adding trust.

**When it applies.** You add or update a dependency, a plugin or a version in `gradle/libs.versions.toml`, or a Dependabot pull request fails with "Dependency verification failed". Dependabot pull requests fail until someone does the steps below on their branch.

**Procedure: review, then regenerate.**

1. Check out the branch (the Dependabot branch, or your own).
2. Attach an emulator or a device. The connected test tasks resolve configurations that only exist once a device is present; without one they fail with "No connected devices!" and the regenerated file is incomplete.
3. Regenerate the file with the same tasks CI runs, in two runs (Gradle merges both into the file). The authoritative lists are `VERIFICATION_TASKS` and `VERIFICATION_TASKS_MINIFIED` in the `env` block of `.github/workflows/ci.yml`; the failing CI job prints the exact commands. At the time of writing:

   ```sh
   ./gradlew --write-verification-metadata sha256 --refresh-dependencies --continue \
     assembleDebug assembleRelease assembleDebugAndroidTest connectedDebugAndroidTest \
     testDebugUnitTest lint detektMain detektTest checkForbiddenDependencies checkR8TestRules \
     checkNoQaPublication checkNoInternetPermission checkKotlinAbi vaultSdkCoverageVerification
   ./gradlew --write-verification-metadata sha256 --refresh-dependencies --continue \
     -Pkyuri.minifiedTests=true :app:packageQa :app:packageQaAndroidTest :app:connectedQaAndroidTest
   ```

   The second run is separate because `-Pkyuri.minifiedTests=true` switches the app's test build type to `qa`. `--refresh-dependencies` is required: without it Gradle skips the files already in its local cache (parent POMs and BOMs), and a clean CI cache then fails on them. Gradle only adds entries; it never removes the ones that are no longer used. Remove stale entries by hand when a dependency leaves the build.
4. Review `git diff gradle/verification-metadata.xml` before committing:
   - Every new or changed artifact is the one the change intends: group, name and version. Anything else (an extra transitive dependency, a different group) needs an explanation.
   - It comes from the expected repository: Google Maven, Maven Central or the Gradle Plugin Portal.
   - A new checksum next to a version that was already listed means the artifact changed upstream without a version bump. Do not commit it; investigate and report it.
5. Commit the regenerated file on that same branch, in the same pull request as the version change.

**A workflow never regenerates the file.** Regenerating without looking accepts whatever the build downloaded, which cancels the protection. For that reason CI only reports the failure and prints this procedure; it does not write, commit or push the file.

## Workflow

Nothing is implemented without an approved OpenSpec change under `openspec/changes/`. The roles and the change cycle are described in [docs/architecture/multi-agent-workflow.md](docs/architecture/multi-agent-workflow.md). Cryptographic code always gets an extra review.

## Language policy

Code, comments, documentation and commit messages are in English. User-facing strings are in Spanish in `values/` with an English translation in `values-en/`; lint fails when a translation is missing.

## Public SDK API changes

A change to the `:vault-sdk` public API must also update [docs/architecture/oss-sdk-api.md](docs/architecture/oss-sdk-api.md) and the ABI dump, regenerated with `./gradlew updateKotlinAbi`. `checkKotlinAbi` fails when the dump is out of date.

## Never commit secrets

No keys, PINs, tokens or real user data in code, logs, screenshots or commits.
