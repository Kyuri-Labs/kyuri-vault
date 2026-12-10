# Upstream

Official Android skill, copied unmodified from [android/skills](https://github.com/android/skills/tree/3b5552aefa4cdf0fe5996a002ff4dea7f0e14fe9/navigation/navigation-3) at commit `3b5552aefa4cdf0fe5996a002ff4dea7f0e14fe9` (2026-12-09). License: Apache-2.0 (`LICENSE.txt`, the repository license), Copyright Google LLC.

- Do not edit the files of this skill; update them by copying a newer upstream commit and changing the commit above.
- When this skill and the project rules disagree (`CLAUDE.md` "Engineering standards", `compose-screen`, `android-security-review`, design D1 and D13 of `create-and-unlock`), the project rules win. In particular:
  - The top-level back stack is rebuilt by `RootViewModel` from `VaultState`; a lock replaces the stack. It is not restored from saved state across a lock or process death, whatever the saveable-back-stack recipes show.
  - Navigation keys never carry secrets (PIN digits, entry content, keys); they may be written to saved state.
  - No deep links: the launcher activity is the only exported component (`android-intent-security`), so the deep-link recipes do not apply.
