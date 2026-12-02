# FIX Standards Support Matrix

> **Status:** draft v2 (Java rework, design commit 11)

This page is the contract for "fully compliant". It lists every FIX standard TuringFix supports, the version, the level of support and the milestone that delivers it. Anything not listed is unsupported.

**Support levels**

| Level | Meaning |
|---|---|
| **Full** | Every normative requirement implemented and covered by conformance tests |
| **Core** | Everything used in practice for trading sessions; documented gaps listed |
| **Read** | Decode / import only |
| **Planned** | Post-1.0 roadmap item |

## Application layer versions

TuringFix ships dictionaries for every application version QuickFIX/J ships, plus FIX Latest from Orchestra.

| Version | BeginString / ApplVerID(1128) | Session transport | Dictionary source | Level | Milestone |
|---|---|---|---|---|---|
| FIX 4.0 | `FIX.4.0` | FIX4 session | QuickFIX XML | Full | M3 |
| FIX 4.1 | `FIX.4.1` | FIX4 session | QuickFIX XML | Full | M3 |
| FIX 4.2 | `FIX.4.2` | FIX.4.2 profile | QuickFIX XML | Full | M3 |
| FIX 4.3 | `FIX.4.3` | FIX4 session | QuickFIX XML | Full | M3 |
| FIX 4.4 | `FIX.4.4` | FIX4 session | QuickFIX XML | Full | M3 |
| FIX 5.0 | ApplVerID `7` | FIXT.1.1 | QuickFIX XML | Full | M3 |
| FIX 5.0 SP1 | ApplVerID `8` | FIXT.1.1 | QuickFIX XML | Full | M3 |
| FIX 5.0 SP2 (+ EPs) | ApplVerID `9` | FIXT.1.1 | QuickFIX XML | Full | M3 |
| FIX Latest | ApplVerID `10` (FIX50SP2 + EPs) | FIXT.1.1 or FIXP | Orchestra XML | Full | M3 |
| Custom dialects | any | any | XML or Orchestra overlay | Full | M3 |

Notes:
- **Per-message ApplVerID**: FIXT sessions may carry ApplVerID(1128) on individual messages, overriding DefaultApplVerID(1137). TuringFix selects the dictionary per message, as QuickFIX/J does.
- **Extension Packs**: FIX Latest is consumed as published (with EPs applied). Users can pin a specific EP level by pinning the Orchestra file.

## Session layer profiles

| Standard | Version / profile | Level | Notes | Milestone |
|---|---|---|---|---|
| FIX Session Layer (ISO 3531-2) | FIX.4.2 profile | Full | Legacy rules (e.g. no NextExpectedMsgSeqNum) | M4 |
| FIX Session Layer | FIX4 profile (4.0–4.4) | Full | 4.0/4.1 quirks handled by profile flags | M4 |
| FIX Session Layer | FIXT profile (FIXT.1.1) | Full | Transport/application split, DefaultApplVerID | M4 |
| FIX Session Layer | LFIXT (lightweight FIXT) | Core | Subset profile; enabled by configuration | M4 |
| Session Layer Test Cases (ISO 3531-3) | all mandatory, plus optional cases where the feature exists | Full | Executable scenario suite | M5 |
| FIX Performance Session Layer (FIXP) | 1.1, point-to-point TCP | Full | Recoverable, Idempotent, Unsequenced, None flows | M7 |
| FIXP | Multicast | Planned | — | post-1.0 |
| FIXP over WebSocket | 1.1 guideline | Planned | — | post-1.0 |

## Encodings

| Standard | Version | Level | Notes | Milestone |
|---|---|---|---|---|
| Tagvalue (ISO 3531-1) | current | Full | Default encoding; ISO-8859-1 single-byte with `data` fields for binary or multibyte content; MessageEncoding(347) with Encoded* fields | M2 |
| Simple Binary Encoding (SBE) | 1.0 Technical Standard; 2.0 RC2 | Full | Little- and big-endian schemas; schema extension; ISO/IEC SBE standard | M7 |
| FAST | 1.1 / 1.x.1 | Planned | Market-data legacy | post-1.0 |
| FIXML | 4.4 / 5.0 SP2 schemas | Planned | Post-trade tooling | post-1.0 |
| FIX JSON encoding | 1.0 | Read (tools only) | Log viewer and debug export | M9 |
| Google Protocol Buffers | RC / Draft | Not planned | — | — |
| ASN.1 | — | Not planned | — | — |

## Framing and security

| Standard | Version | Level | Notes | Milestone |
|---|---|---|---|---|
| Simple Open Framing Header (SOFH) | 1.0 | Full | 6-octet header (4-byte length including header, 2-byte encoding type, big-endian); SBE LE encoding type `0xEB50`, BE `0x5BE0`; other registered codes recognised | M7 |
| FIX-over-TLS (FIXS) | 1.0 | Full | JDK `SSLEngine`; TLS 1.2 minimum, TLS 1.3 preferred; cipher policy per FIXS recommendations; mutual TLS | M8 |

## Metadata

| Standard | Version | Level | Notes | Milestone |
|---|---|---|---|---|
| QuickFIX XML data dictionary | de-facto | Full | Same element names and semantics as QuickFIX (`fields`, `messages`, `components`, `group`, `required`) | M3 |
| FIX Orchestra | 1.0 Technical Standard; 1.1 RC2 elements read where present | Core | Messages, components, groups, fields, code sets, datatypes, presence. Score DSL conditional rules and workflows are imported but **not enforced at runtime** in 1.0 | M3 |
| FIX Repository (Unified/legacy) | 2010 edition | Read | Converted to IR via the Orchestra or QuickFIX path | M3 |

## Explicitly unsupported (1.0)

- FIX 2.7 and 3.0 (pre-4.0 versions are not used in production today).
- FIXatdl (algorithm UI definitions): out of scope for an engine.
- FIX MMT, application-level semantics beyond validation (order state machines, trade flagging logic).
- Orchestra workflow execution and conditional-rule enforcement (planned post-1.0 as optional "rules of engagement" validation).
- FPGA offload.

## QuickFIX/J parity checklist

Feature-by-feature parity with **QuickFIX/J** (the reference for "QuickFIX-like" on the JVM; QuickFIX C++ behaves the same at the session level). This list is the acceptance contract for goal **G1**.

| Area | QuickFIX/J feature | TuringFix | Milestone |
|---|---|---|---|
| Versions | FIX 4.0–4.4, 5.0, 5.0 SP1, 5.0 SP2, FIXT 1.1 | ✓ plus FIX Latest | M3 |
| Roles | `SocketInitiator`, `SocketAcceptor`, `ThreadedSocketInitiator/Acceptor` | ✓ `Engine` with initiator/acceptor sessions on shards (threading by configuration) | M5 |
| Application | `quickfix.Application`: onCreate / onLogon / onLogout / toAdmin / fromAdmin / toApp / fromApp | ✓ same seven callbacks (zero-GC signatures) | M5 |
| Exceptions | DoNotSend, RejectLogon, FieldNotFound, IncorrectTagValue, IncorrectDataFormat, UnsupportedMessageType | ✓ as return codes (no exceptions on the hot path); compat shim maps them to the QuickFIX/J exceptions | M5 / M9 |
| Message cracker | `MessageCracker` (annotation or overload based) | ✓ generated dispatcher; shim supports `MessageCracker` | M3 / M9 |
| Message factory | `DefaultMessageFactory`, generated `quickfix.fixNN` message classes | ✓ generated flyweights; shim provides allocating `quickfix.Message` | M3 / M9 |
| Validation | UseDataDictionary, ValidateFieldsOutOfOrder, ValidateFieldsHaveValues, ValidateUserDefinedFields, AllowUnknownMsgFields, ValidateIncomingMessage, ValidateChecksum, CheckCompID | ✓ same keys | M2 / M4 |
| Schedules | StartTime/EndTime, StartDay/EndDay, TimeZone, NonStopSession, Weekdays | ✓ | M4 |
| Sequence handling | ResetOnLogon/Logout/Disconnect, RefreshOnLogon, SendRedundantResendRequests, ResendRequestChunkSize, EnableNextExpectedMsgSeqNum | ✓ | M4 |
| Latency check | CheckLatency, MaxLatency | ✓ | M4 |
| Timestamps | TimeStampPrecision (SECONDS / MILLIS / MICROS / NANOS) | ✓ | M2 |
| Stores | MemoryStore, FileStore, CachedFileStore, JdbcStore, NoopStore | ✓ Memory, mapped journal, Noop; JDBC via the external-store adapter (post-1.0) | M6 |
| Logs | ScreenLog, FileLog, SLF4JLog, JdbcLog | ✓ binary log + text decoder, screen log, SLF4J bridge (async, off the hot path) | M6 / M9 |
| SSL | `SocketUseSSL` with Java keystores (`SocketKeyStore`, `SocketTrustStore`, …) | ✓ FIXS via JDK `SSLEngine`, same keystore settings | M8 |
| Proxy / failover | SocketConnectHost<n>/Port<n>, ProxyType/ProxyHost/ProxyPort | ✓ failover; proxies post-1.0 | M5 |
| Dynamic sessions | `DynamicAcceptorSessionProvider` templates | ✓ (should) | M5 |
| JMX | `quickfixj-jmx` session MBeans | ✓ session MBeans + admin CLI | M9 |
| Settings file | `.cfg` [DEFAULT]/[SESSION] | ✓ same format and keys | M5 |
| Acceptance tests | `.def` scenario files | ✓ imported and run | M5 |
