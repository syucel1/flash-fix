# Security

> **Status:** draft v1 (design commit 6)\
> **Satisfies:** FR-TRN-03, FR-SES-10, NFR-SEC-01..03, NFR-REL-02

## Threat model

| Threat | Example | Mitigations |
|---|---|---|
| Malicious or buggy counterparty | Oversized BodyLength, deeply nested groups, malformed numbers, SOH in values, endless resend requests | Hard limits enforced before processing; fuzzed decoders; rate limits on admin messages; session-level rejects per spec |
| Network attacker (eavesdrop or tamper) | Credentials or orders captured on shared networks | FIXS (TLS 1.2+/1.3), mutual TLS, certificate pinning per session |
| Impersonation | Logon with another firm's CompIDs | Source-IP allowlists, client certificates mapped to CompIDs, Logon credential hook |
| Local disclosure | Passwords in logs, configs or core dumps | Masked logging, secret references in config, journal files with restrictive permissions |
| Resource exhaustion | Connection floods to acceptors | Accept-rate limits, unauthenticated-connection cap, LogonTimeout, per-IP limits |
| Supply chain | Compromised dependency | Minimal pinned dependencies with hashes (ADR-0006), SBOM, reproducible builds |

## FIXS / TLS (FR-TRN-03)

TuringFix implements the FIX-over-TLS (FIXS) recommendations with **OpenSSL 3**:

- **Protocols:** TLS 1.3 preferred, TLS 1.2 minimum. SSL and TLS ≤ 1.1 are disabled.
- **Ciphers:** AEAD suites only (AES-GCM, ChaCha20-Poly1305), with ECDHE key exchange for TLS 1.2. Configurable via `TFX.TlsCipherSuites` / `TFX.TlsCiphers12`.
- **Authentication:** server certificate verification against the configured CA bundle and hostname (initiator); optional client certificates (mutual TLS) with `TFX.TlsRequireClientCert=Y` on acceptors.
- **Identity binding:** `TFX.TlsAllowedSubjects` maps certificate subject / SAN to the session's CompIDs, so a valid certificate for firm A cannot log on as firm B.
- **Settings compatibility:** QuickFIX's SSL keys (`SocketUseSSL`, `SocketCertificateFile`, `SocketPrivateKeyFile`, `SocketCAFile`, …) are accepted and mapped.

### Keeping TLS off the critical path

| Phase | Where | Notes |
|---|---|---|
| Handshake | Service thread, before hand-over to the shard | Expensive (asymmetric crypto); never on a shard |
| Record encryption/decryption, mode 1 (**default on Linux ≥ 5.x**) | **Kernel TLS (kTLS)**: after the handshake, keys are installed with `setsockopt(SOL_TLS, TLS_TX/TLS_RX)` | The shard keeps using plain `send`/`recv`; the kernel (or a NIC with TLS offload) does the AES-GCM. No user-space TLS state on the hot path |
| Record encryption/decryption, mode 2 (fallback) | OpenSSL with memory BIOs on the shard | About 0.3–1 µs per small record with AES-NI; data still flows through the same rings |
| Renegotiation / key update | Handled by OpenSSL or the kernel | TLS 1.2 renegotiation disabled |

## Authentication (FR-SES-10)

- Logon fields Username(553), Password(554), NewPassword(925), EncryptedPasswordMethod(1400), EncryptedPassword(1402) and EncryptedNewPassword(1404) are exposed to the application's `fromAdmin` (acceptor) and `toAdmin` (initiator) callbacks. The application validates or populates them.
- Built-in helpers: a constant-time compare, and a pluggable `Authenticator` interface for acceptors (for example a hashed-password file or an LDAP adapter post-1.0).
- **Source-IP allowlists** per acceptor session: `TFX.AllowedRemoteAddresses=10.1.2.0/24,10.9.9.9`.
- FIXP: Credentials in Negotiate/Establish go through the same interface. Venue profiles can add signing (for example HMAC over selected fields).

## Input hardening (NFR-SEC-01, NFR-REL-02)

Limits are checked **before** the corresponding work is done:

| Limit | Default | Enforced in |
|---|---|---|
| `MaxMessageSize` | 64 KiB | Framer (as soon as BodyLength / SOFH length is read) |
| `TFX.MaxFieldsPerMessage` | 2,048 | Tokenizer |
| `TFX.MaxGroupDepth` | 8 | Structurer |
| `TFX.MaxNumInGroup` | 10,000 | Structurer (also bounded by the message size) |
| `TFX.MaxTagNumber` | 99,999,999 | Tokenizer |
| `TFX.MaxResendRange` | unlimited | Session (cap abusive ResendRequests) |
| `TFX.AdminRateLimit` | 100 msg/s | Session (TestRequest / ResendRequest floods) |
| `TFX.MaxUnauthenticatedConnections` | 64 | Acceptor listener |

All decoders (tagvalue framer and tokenizer, structurer, validator, SOFH, SBE flyweights, FIXP state machine, settings parser, dictionary loaders) have libFuzzer targets running in CI and nightly ([Testing and Compliance](16-testing-and-compliance.md#property-and-fuzz-tests)).

## Secrets handling (NFR-SEC-02)

- **Never logged.** Tags 554, 925, 1402 and 1404, plus RawData(96) when inside a Logon, are masked (`554=****`) in every log output: text, binary journal decode, pretty printer and admin views. Masking happens at the formatter, so the binary journal keeps exact bytes for resend correctness. Journals are therefore protected by file permissions (`0600`) and optional at-rest encryption via the filesystem.
- **Config references instead of literals:** `Password=${env:ACME_FIX_PW}` or `${file:/run/secrets/acme_pw}`. Literal passwords in config files trigger a start-up warning.
- Key material for TLS is loaded once and held only by OpenSSL or the kernel. TuringFix never copies private keys into its own buffers.

## Operational security

- Admin interface bound to localhost (or a Unix socket) by default, with optional token auth. It is never exposed on the trading network ([Observability and Metrics](15-observability-and-metrics.md#admin-interface)).
- Releases are signed and ship with an SPDX SBOM. CI runs dependency vulnerability scanning.
- A `SECURITY.md` defines the vulnerability disclosure process before the first public release.
