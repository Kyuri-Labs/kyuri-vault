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

## Workflow

Nothing is implemented without an approved OpenSpec change under `openspec/changes/`. The roles and the change cycle are described in [docs/architecture/multi-agent-workflow.md](docs/architecture/multi-agent-workflow.md). Cryptographic code always gets an extra review.

## Language policy

Code, comments, documentation and commit messages are in English. User-facing strings are in Spanish in `values/` with an English translation in `values-en/`; lint fails when a translation is missing.

## Public SDK API changes

A change to the `:vault-sdk` public API must also update [docs/architecture/oss-sdk-api.md](docs/architecture/oss-sdk-api.md) and the ABI dump, regenerated with `./gradlew updateKotlinAbi`. `checkKotlinAbi` fails when the dump is out of date.

## Never commit secrets

No keys, PINs, tokens or real user data in code, logs, screenshots or commits.
