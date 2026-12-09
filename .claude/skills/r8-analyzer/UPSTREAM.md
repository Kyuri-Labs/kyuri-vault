# Upstream

Official Android skill, copied unmodified from [android/skills](https://github.com/android/skills/tree/3b5552aefa4cdf0fe5996a002ff4dea7f0e14fe9/performance/r8-analyzer) at commit `3b5552aefa4cdf0fe5996a002ff4dea7f0e14fe9` (2026-12-09). License: Apache-2.0 (`LICENSE.txt`, the repository license), Copyright Google LLC.

- Do not edit the files of this skill; update them by copying a newer upstream commit and changing the commit above.
- When this skill and the project rules disagree (`CLAUDE.md` "Engineering standards", `android-security-review`, design D1 and D2 of `encryption-and-keys`), the project rules win. Example: the SDK consumer rules keep deliberate duplicates of library rules for the argon2kt and SQLCipher JNI surface; the skill may flag them as redundant, and they stay.
- The Python scripts under `scripts/` only read local build outputs; they need `protobuf` and are run by hand, never by CI.
