# vault-crypto Specification

## Purpose

Cryptographic base of the vault inside `:vault-sdk`: how the PIN and a device-bound secret become the key that protects the Vault Key, how the Vault Key yields the database and field keys, the format of encrypted fields and the form of the database key. Every primitive is checked against official test vectors.

## Requirements

### Requirement: PIN key derivation
The SDK SHALL derive the PIN secret with Argon2id (version 0x13) using the `KdfParams` of the active `SecurityPolicy` (by default 64 MiB, 3 iterations, parallelism 1), a 16-byte random salt per vault and a 32-byte output. It MUST NOT lower the parameters for any reason, and the PIN and intermediate buffers SHALL be zeroed after use. (RNF-02, RNF-04, HU-01, HU-04)

#### Scenario: Reference vector
- **WHEN** the derivation runs with the inputs of the Argon2id version 0x13 test vectors of the Argon2 reference implementation (no secret, no associated data), including the 65 536 KiB case
- **THEN** its output equals the published tag byte for byte

#### Scenario: Cross-check with an independent implementation
- **WHEN** the derivation runs with the project parameters (65 536 KiB, 3 iterations, parallelism 1, 16-byte salt, 32-byte output) on several PINs and salts
- **THEN** each output equals the one computed by an independent Argon2id implementation used only in tests

#### Scenario: Default parameters
- **WHEN** a vault uses `SecurityPolicy.DEFAULT`
- **THEN** the derivation uses 65 536 KiB, 3 iterations and parallelism 1

#### Scenario: Memory cannot be allocated
- **WHEN** the memory for a derivation cannot be allocated
- **THEN** the operation returns `VaultError.InsufficientMemory`, no key material is produced, the PIN buffer is zeroed and the parameters are unchanged

#### Scenario: Cancelled derivation
- **WHEN** the caller is cancelled while a derivation is running
- **THEN** the cancellation propagates to the caller and every buffer of the derivation is zeroed

### Requirement: Device-bound secret
The SDK SHALL obtain a device secret as an HMAC-SHA256, computed inside the Android Keystore with a non-exportable key, over the vault salt and a fixed label. The key SHALL be created without a user-authentication requirement, usable only while the device is unlocked, in StrongBox when the device offers it and in the TEE otherwise. Its material MUST never be readable by the app process. (RNF-02, RF-01, HU-01)

#### Scenario: Key not exportable
- **WHEN** the device-secret key is inspected after creation
- **THEN** its encoded key material is not available, and on a device with secure hardware it reports the StrongBox or TEE security level

#### Scenario: StrongBox unavailable
- **WHEN** the device has no StrongBox
- **THEN** the key is created in the TEE and the device secret is still produced

#### Scenario: Same salt, same secret
- **WHEN** the device secret is computed twice with the same key and salt
- **THEN** both results are equal, and a different salt gives a different result

#### Scenario: Device locked
- **WHEN** the device secret is requested while the device is locked with a secure lock screen
- **THEN** the Keystore refuses the operation and the SDK returns a typed `VaultError`, never a secret

#### Scenario: Key missing
- **WHEN** the device-secret key has been deleted
- **THEN** the device secret cannot be computed and the operation returns `VaultError.KeyInvalidated`, never a secret derived without the key

### Requirement: Key derivation labels
The SDK SHALL derive every key below the PIN secret with HKDF-SHA256 and a distinct, versioned label for each purpose: `kyuri/kek-pin/v1` for the key-encryption key from the PIN secret and the device secret, `kyuri/db/v1` for the database key and `kyuri/field/v1` for the field key, each 32 bytes. Keys for different purposes MUST never be equal. (RNF-01, RNF-02)

#### Scenario: Reference vectors
- **WHEN** the HKDF implementation runs the SHA-256 test cases of RFC 5869
- **THEN** every output equals the published OKM

#### Scenario: Domain separation
- **WHEN** the database key and the field key are derived from the same Vault Key
- **THEN** they differ from each other and from the Vault Key

#### Scenario: Both inputs required
- **WHEN** the key-encryption key is derived with the correct PIN secret but a different device secret, or with the correct device secret but a different PIN secret
- **THEN** the result differs from the key derived with both correct inputs

### Requirement: Vault Key wrapping
The SDK SHALL generate the Vault Key as 32 random bytes from a cryptographically secure generator and store it only wrapped with the key-encryption key using AES-256-GCM with a random IV and an AAD bound to the wrapping version. Unwrapping with any other key, or a wrapped value with any altered byte, SHALL fail as an integrity failure. The unwrapped Vault Key SHALL exist only in memory and SHALL be zeroed when released. (RNF-02, RNF-04, RF-01, HU-01, HU-04)

#### Scenario: Round trip
- **WHEN** a Vault Key is wrapped and then unwrapped with the same key-encryption key
- **THEN** the unwrapped bytes equal the original Vault Key

#### Scenario: Wrong PIN
- **WHEN** a Vault Key is unwrapped with a key-encryption key derived from a different PIN
- **THEN** the operation returns `VaultError.IntegrityFailure` and exposes no plaintext

#### Scenario: Tampered wrap
- **WHEN** any single byte of the wrapped Vault Key is changed
- **THEN** unwrapping returns `VaultError.IntegrityFailure`

#### Scenario: Release
- **WHEN** the in-memory Vault Key is released
- **THEN** every byte of its buffer is zero and later access to it fails as a programming error

### Requirement: Field encryption format
The SDK SHALL encrypt each sensitive field with AES-256-GCM under the field key and store it as `ver (1 byte) ‖ IV (12 bytes) ‖ ciphertext ‖ tag (16 bytes)`, with `ver = 0x01`, a new random IV on every write and the AAD `entry_id ‖ ":" ‖ column_name ‖ ":" ‖ ver`. Decryption SHALL fail as an integrity failure when the tag, the AAD, the version or the length does not match. (RNF-01, HU-08 to HU-14)

#### Scenario: Reference vectors
- **WHEN** the AES-256-GCM primitive runs the NIST CAVP and Wycheproof AES-GCM test cases with 96-bit IVs and 128-bit tags
- **THEN** valid cases produce the published ciphertext and tag, and invalid cases are rejected

#### Scenario: Blob moved to another entry or column
- **WHEN** a blob written for one entry or column is decrypted for another
- **THEN** decryption returns `VaultError.IntegrityFailure`

#### Scenario: Unknown version or truncated blob
- **WHEN** a blob has a version other than `0x01` or is shorter than 29 bytes
- **THEN** decryption returns `VaultError.IntegrityFailure` without attempting to decrypt

#### Scenario: Empty value
- **WHEN** an empty value is encrypted
- **THEN** the blob is 29 bytes long and decrypts to an empty value

### Requirement: Random IV on every encryption
Every AES-256-GCM encryption in the SDK (fields and the wrapped Vault Key) SHALL use a new 96-bit IV drawn from a cryptographically secure random generator at the moment of encryption. No caller SHALL be able to supply or reuse an IV, and the SDK MUST NOT reuse a stored IV when it rewrites a value. (RNF-01)

#### Scenario: Same plaintext twice
- **WHEN** the same plaintext is encrypted twice with the same key, entry and column
- **THEN** the two blobs have different IVs and different ciphertexts, and both decrypt to the plaintext

#### Scenario: Rewrite of a value
- **WHEN** a stored value is rewritten with the same content
- **THEN** the new blob carries a new IV, different from the previous one

#### Scenario: No repeated IV in a large sample
- **WHEN** 100 000 values are encrypted with the same key
- **THEN** all 100 000 IVs are distinct and 12 bytes long

#### Scenario: No IV parameter
- **WHEN** the internal encryption interface is inspected
- **THEN** it offers no way to pass an IV

#### Scenario: Altered AAD
- **WHEN** a blob is decrypted with an AAD that differs in any byte from the one used to encrypt it
- **THEN** decryption returns `VaultError.IntegrityFailure` and exposes no plaintext

#### Scenario: Truncated blob
- **WHEN** a valid blob loses any number of bytes from its end
- **THEN** decryption returns `VaultError.IntegrityFailure` and exposes no plaintext

### Requirement: Database key form
The SDK SHALL open the encrypted database with the 32-byte database key passed as a SQLCipher raw key, written as the ASCII bytes of `x'` followed by 64 lowercase hexadecimal digits and `'`, so SQLCipher applies no passphrase derivation. The key bytes SHALL be built without an intermediate string and zeroed after the database is closed. (RNF-01, RNF-18)

#### Scenario: Raw key accepted
- **WHEN** a database created by the SDK is opened on a separate connection keyed with `PRAGMA key = "x'<hex>'"` using the same 32 bytes
- **THEN** the database opens and its content is readable

#### Scenario: Same bytes as passphrase rejected
- **WHEN** the same 32 bytes are passed as a passphrase
- **THEN** the database does not open

#### Scenario: Wrong key
- **WHEN** the database is opened with a different 32-byte key
- **THEN** opening fails with `VaultError.Storage(DATABASE)` and no data is read

#### Scenario: Key zeroed after close
- **WHEN** the database is closed
- **THEN** the buffer that held the key contains only zeros

### Requirement: Independent test vectors
Expected values in cryptographic tests SHALL come from official, cited sources (the Argon2 reference implementation, RFC 5869, NIST CAVP, Wycheproof). Tests MUST NOT compute their expected values with the implementation under test or with another code path of the SDK. An independent implementation MAY be used for cross-checks only as a test dependency, never in production code. (RNF-15)

#### Scenario: Vector provenance
- **WHEN** a cryptographic test is reviewed
- **THEN** every expected value is a literal with a comment naming its source, or comes from a vendored file whose source, version and checksum are recorded next to it, and the vendored file is unmodified

### Requirement: Attempts integrity key
The SDK SHALL protect the failure counter, the remaining lockout wait, the wipe option and the stored timeouts in `vault.keys` with an HMAC-SHA256 under a dedicated, non-exportable Keystore key, separate from the PIN key and usable while the device is locked. The MAC SHALL cover a fixed, versioned, injective encoding of those fields and SHALL be compared in constant time. (RF-04, RF-28, HU-05)

#### Scenario: Unchanged file
- **WHEN** `vault.keys` is read back as it was written
- **THEN** the MAC verifies

#### Scenario: One field edited
- **WHEN** any one of the counter, the remaining wait, the wipe option or a stored timeout is changed in the file
- **THEN** the MAC does not verify and the maximum wait applies

#### Scenario: Checkpoint with the screen off
- **WHEN** the remaining wait is checkpointed while the device is locked
- **THEN** the MAC is computed and the write succeeds

#### Scenario: Key separation
- **WHEN** the attempts key and the PIN key are inspected in the Keystore
- **THEN** they are two distinct, non-exportable keys

#### Scenario: Key missing
- **WHEN** the attempts key is missing at start
- **THEN** the MAC cannot be computed and the vault is `Unrecoverable(ATTEMPTS_MAC_UNVERIFIABLE)`
