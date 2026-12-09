# Multi-agent workflow — Kyuri Vault

Status: v0.1 · 2026-12-09

Goal: use the right model for each kind of work, with OpenSpec as the contract between agents. Opus decides and reviews, Haiku reads, Sonnet implements.

## 1. Roles

### 1.1 Orchestrator — Opus
It is the main Claude Code session (`/model opus`).

Responsibilities:
- Interpret requests and analyze requirements.
- Create and manage OpenSpec proposals.
- Define architectural decisions.
- Approve each proposal before implementation starts.
- Break work down into tasks.
- Review the implementation.
- Validate that the specifications are met.

It does not implement feature code except for minor fixes during review.

### 1.2 Reader — Haiku
`reader` subagent (`.claude/agents/reader.md`).

Responsibilities:
- Explore the code and read documentation.
- Investigate existing implementations.
- Analyze dependencies.
- Retrieve technical context.

Permissions: read-only (`Read`, `Grep`, `Glob`). It has no `Edit`, `Write` or `Bash`. It returns findings with paths and lines, without design opinions.

### 1.3 Implementer — Sonnet
`implementer` subagent (`.claude/agents/implementer.md`).

Responsibilities:
- Implement already approved OpenSpec tasks.
- Modify code and create tests.
- Update affected documentation.
- Mark tasks as completed when appropriate.

Permissions: read, edit and run Gradle and tests. It works only within the scope of the task it receives.

## 2. Lifecycle of a change

1. **Request.** The user asks the orchestrator for something.
2. **Context.** The orchestrator asks the reader for the needed context (files, dependencies, current specs) and receives a summary.
3. **Proposal.** The orchestrator creates the proposal in OpenSpec: motivation, scope, affected specs, decisions and task list.
4. **Approval.** The orchestrator reviews the proposal and approves it. Changes that alter closed decisions in `CLAUDE.md` or the public API require user confirmation.
5. **Implementation.** The orchestrator hands tasks to the implementer, one at a time or in independent groups. Each handoff includes: OpenSpec task, relevant files, acceptance criteria and limits.
6. **Review.** The orchestrator reviews the diff against the spec and the requirements (RF, RNF, HU). If it fails, it returns concrete feedback to the implementer.
7. **Validation.** Tests, lint, detekt and `checkKotlinAbi` are run. With everything green, the orchestrator archives the change in OpenSpec.

## 3. Delegation rules

| Situation | Who |
|---|---|
| Find where something is, understand a dependency | Reader |
| Decide between two designs | Orchestrator |
| Write a class with an approved spec | Implementer |
| Write tests for an approved task | Implementer |
| Change the SDK public API | Orchestrator decides; implementer executes |
| Cryptographic code, keys, Keystore, PIN, attempt counter | Implementer writes; **the orchestrator always reviews line by line** |
| Fix a one-line review error | Orchestrator or implementer |
| Tasks without an approved spec | Nobody implements: proposal first |

Project security rules that apply to all roles:
- No secret, PIN or key in logs, error messages, screenshots or commits.
- The app does not import `com.kyuri.vault.internal.*` nor add cryptographic, database or network dependencies.
- Public API changes require updating `docs/architecture/oss-sdk-api.md` and the `.api` file.
- Cryptographic test vectors are never generated with the implementation under test.

## 4. Handoff format to the implementer

```
Task: <OpenSpec id and title>
Context: <reader summary, paths>
Scope: <files it may touch>
Out of scope: <what it must not touch>
Acceptance criteria: <tests and behaviors>
Verification commands: <gradle tasks>
```

Expected answer from the implementer: changed files, added tests and their result, tasks marked as completed, questions or deviations.

## 5. Orchestrator review criteria

1. The implementation meets every scenario of the spec.
2. There are no out-of-scope changes.
3. The public API matches `oss-sdk-api.md`.
4. Tests cover error cases and limits, not only the happy path.
5. No secrets leak; sensitive buffers are cleared.
6. Lint, detekt, `checkKotlinAbi` and gitleaks pass.

## 6. Configuration in Claude Code

- Orchestrator: main session with the Opus model.
- Subagents: `.claude/agents/reader.md` (`haiku` model, read-only tools) and `.claude/agents/implementer.md` (`sonnet` model).
- The definitions live in the repository, so anyone who clones the project gets the same workflow.

## 7. Risks

| Risk | Mitigation |
|---|---|
| The reader summarizes poorly and the orchestrator decides with incomplete context | Ask for paths and lines; the orchestrator opens critical files directly. |
| The implementer widens the scope | "Out of scope" field and diff review. |
| Subtle crypto bugs that tests do not catch | Mandatory review by the orchestrator and external test vectors. |
| Cost of over-delegation | Small tasks are solved in the main session without a subagent. |
