# Security policy

## Reporting a vulnerability

Report vulnerabilities privately through GitHub private vulnerability reporting: [open a private security advisory](https://github.com/Kyuri-Labs/kyuri-vault/security/advisories/new) (repository **Security** tab → **Report a vulnerability**). Published advisories are listed at [https://github.com/Kyuri-Labs/kyuri-vault/security/advisories](https://github.com/Kyuri-Labs/kyuri-vault/security/advisories). Please do not open public [issues](https://github.com/Kyuri-Labs/kyuri-vault/issues), pull requests or discussions for vulnerabilities, and do not include real secrets in any report.

## Scope

In scope: the `:vault-sdk` and `:app` code in this repository (key handling, encryption, storage, PIN and lockout, backup, clipboard handling) and the build and CI configuration.

Out of scope: attacks that require an already compromised device beyond the accepted risks below, and vulnerabilities in third-party dependencies that are not exploitable through this project.

## Accepted risks

Known and accepted risks are documented in section 7 of [docs/product/oss-requirements.md](docs/product/oss-requirements.md). One example: on a rooted or hooked device, the Keystore secret can be extracted once and PINs can then be tried offline; only the cost of Argon2id slows that down.
