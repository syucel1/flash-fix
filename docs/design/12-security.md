# Security

> **Status:** draft v2 (Java rework, design commit 14)\
> **Satisfies:** FR-TRN-03, FR-SES-10, NFR-SEC-01..03, NFR-REL-02

## Threat model

| Threat | Example | Mitigations |
|---|---|---|
| Malicious or buggy counterparty | Oversized BodyLength, deeply nested groups, malformed numbers, SOH in values, endless resend requests | Hard limits enforced before processing; fuzzed decoders; rate limits on admin messages; session-level rejects per spec |
| Network attacker (eavesdrop or tamper) | Credentials or orders captured on shared networks | FIXS (TLS 1.2+/1.3), mutual TLS, certificate pinning per session |
| Impersonation | Logon with another firm's CompIDs | Source-IP allowlists, client certificates mapped to CompIDs, Logon credential hook |
| Local disclosure | Passwords in logs, configs or core dumps | Masked logging, secret references in config, journal files with restrictive permissions |
| Resource exhaustion | Connection floods to acceptors | Accept-rate limits, unauthenticated-connection cap, LogonTimeout, per-IP limits |
| Supply chain | Compromised dependency | Dependency-free core, pinned test/tool dependencies with Gradle checksum verification (ADR-0009), SBOM, reproducible builds |

## FIXS / TLS (FR-TRN-03)

TuringFix implements the FIX-over-TLS (FIXS) recommendations with the JDK's **`SSLEngine`** (JSSE). This needs no native library and works on every supported platform:

- **Protocols:** TLS 1.3 preferred, TLS 1.2 minimum. SSL and TLS ≤ 1.1 are disabled (`setEnabledProtocols`).
- **Ciphers:** AEAD suites only (AES-GCM, ChaCha20-Poly1305), with ECDHE key exchange for TLS 1.2. Configurable via `TFX.TlsCipherSuites`.
- **Authentication:** server certificate verification against the configured trust store, plus endpoint identification (`HTTPS`-style hostname checks) for initiators. Optional client certificates (mutual TLS) with `TFX.TlsRequireClientCert=Y` on acceptors.
- **Identity binding:** `TFX.TlsAllowedSubjects` maps the certificate subject / SAN to the session's CompIDs, so a valid certificate for firm A cannot log on as firm B.
- **Settings compatibility:** QuickFIX/J's SSL keys (`SocketUseSSL`, `SocketKeyStore`, `SocketKeyStorePassword`, `SocketTrustStore`, `SocketTrustStorePassword`, `EnabledProtocols`, `CipherSuites`, `NeedClientAuth`, …) are accepted and mapped.

### Keeping TLS off the critical path, and garbage-free

| Phase | Where | Notes |
|---|---|---|
| Handshake | Service thread, before hand-over to the shard | Expensive (asymmetric crypto) and allocating; never on a shard |
| Record wrap / unwrap | Shard thread, `SSLEngine.wrap` / `unwrap` between the off-heap plaintext buffers and pre-sized direct network buffers | AES-GCM uses CPU intrinsics (AES-NI, CLMUL). Roughly 0.5–1.5 µs per small record |
| Buffer sizing | Network and application buffers sized from `SSLSession.getPacketBufferSize()` / `getApplicationBufferSize()` once, at hand-over | No growth or reallocation in steady state |
| Key update / renegotiation | TLS 1.3 key updates handled by the engine; TLS 1.2 renegotiation disabled | Delegated tasks (`getDelegatedTask`) run on the service thread |

**Zero-GC caveat, stated honestly:** the JDK does not promise that `SSLEngine.wrap/unwrap` is allocation-free in steady state on every JDK version and cipher suite. TuringFix therefore:

1. Measures it. `AllocationGuard` tests and Epsilon-GC runs cover TLS sessions on each supported JDK in CI.
2. Reports any residual allocation in the release notes, per JDK and cipher.
3. Offers **TLS offload** as a supported deployment for the strictest latency budgets: an stunnel / HAProxy / NIC TLS proxy on the same host, with the engine speaking plain TCP on loopback.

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

All decoders (tagvalue framer and tokenizer, structurer, validator, SOFH, SBE flyweights, FIXP state machine, settings parser, dictionary loaders) have Jazzer fuzzer targets running in CI and nightly ([Testing and Compliance](16-testing-and-compliance.md#property-and-fuzz-tests)).

## Secrets handling (NFR-SEC-02)

- **Never logged.** Tags 554, 925, 1402 and 1404, plus RawData(96) when inside a Logon, are masked (`554=****`) in every log output: text, binary journal decode, pretty printer and admin views. Masking happens at the formatter, so the binary journal keeps exact bytes for resend correctness. Journals are therefore protected by file permissions (`0600`) and optional at-rest encryption via the filesystem.
- **Config references instead of literals:** `Password=${env:ACME_FIX_PW}` or `${file:/run/secrets/acme_pw}`. Literal passwords in config files trigger a start-up warning.
- Key material is loaded once into a `KeyStore` and held by the JDK's `KeyManager`. TuringFix never copies private keys into its own buffers, and keystore passwords are cleared (`char[]` zeroed) after loading.

## Operational security

- Admin interface bound to localhost (or a Unix socket) by default, with optional token auth. It is never exposed on the trading network ([Observability and Metrics](15-observability-and-metrics.md#admin-interface)).
- Releases are signed and ship with a CycloneDX SBOM. CI runs dependency vulnerability scanning.
- A `SECURITY.md` defines the vulnerability disclosure process before the first public release.
