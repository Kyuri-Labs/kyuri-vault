# Vendored test vectors

Files in this directory are downloaded unmodified from the sources below. They are data: tests parse them,
nothing executes them. `.gitattributes` marks the directory `-text` so line endings are never rewritten.
`VectorChecksumTest` fails if any file differs from the SHA-256 recorded here.

Both files hold expected values for AES-256-GCM (design D11 of the `encryption-and-keys` change). Neither was
produced with SDK code.

## aes_gcm_test.json

- Source: Project Wycheproof, `testvectors_v1/aes_gcm_test.json`
- URL: https://github.com/C2SP/wycheproof/blob/e0df04e0c033f2d25c5051dd06230336c7822358/testvectors_v1/aes_gcm_test.json
- Commit: `e0df04e0c033f2d25c5051dd06230336c7822358` (2025-10-07), the last commit that touched the file
- Downloaded: 2026-12-09
- SHA-256: `985e5ecc172e181eaf49e89508b9470dcf478002eb7e8559c707eb42dc97dfe7`

## gcmEncryptExtIV256.rsp

- Source: NIST Cryptographic Algorithm Validation Program, GCM test vectors (`gcmtestvectors.zip`, CAVS 14.0,
  generated 2012-08-31). The file is the member `gcmEncryptExtIV256.rsp` of the archive.
- URL: https://csrc.nist.gov/CSRC/media/Projects/Cryptographic-Algorithm-Validation-Program/documents/mac/gcmtestvectors.zip
- Downloaded: 2026-12-09
- SHA-256 of the archive `gcmtestvectors.zip` (not vendored): `f9fc479e134cde2980b3bb7cddbcb567b2cd96fd753835243ed067699f26a023`
- SHA-256 of `gcmEncryptExtIV256.rsp` as stored here: `4448b4998c3f58cd9f5542ddf7c573189a721ff3d3ac24cd5177bb4910a787f8`

## Not vendored (literals in the tests, with a source comment)

- RFC 5869 Appendix A, test cases 1 to 3 (HKDF-SHA256): https://www.rfc-editor.org/rfc/rfc5869#appendix-A
- Argon2 reference implementation, `src/test.c` of https://github.com/P-H-C/phc-winner-argon2 at commit
  `f57e61e19229e23c4445b85494dbf7c07de721cb` (HEAD on 2026-12-09; `test.c` last changed in
  `92cd2e19b50b9a58d177e61e1d8ce925315d3d91`, 2020-07-05). The two tags are on lines 234 and 242 of that file
  (Argon2id, version 0x13, `password`/`somesalt`, t = 2, p = 1, 32 bytes; `m = 16` and `m = 8` are log2 values,
  that is 65 536 KiB and 256 KiB). SHA-256 of `test.c`: `ec518844e823fb6a1bd38f79f2b5d1bbddf23f490c0a343c450aa8e3f5af5988`.
