# Configuration

> **Status:** draft v2 (Java rework, design commit 14)\
> **Satisfies:** FR-CFG-01..04, G7

## Format

FlashFix reads the **QuickFIX/J settings format** unchanged (FR-CFG-01): INI-style text with one `[DEFAULT]` section and any number of `[SESSION]` sections. Session values override defaults. Comments start with `#`.

```ini
[DEFAULT]
ConnectionType=initiator
FileStorePath=/var/lib/ffx/store
FileLogPath=/var/log/ffx
StartTime=00:00:00
EndTime=23:59:59
TimeZone=Europe/London
HeartBtInt=30
ReconnectInterval=5
UseDataDictionary=Y
ValidateUserDefinedFields=N
TimeStampPrecision=MICROS
# FlashFix extensions use the FFX. prefix and are ignored by QuickFIX/J
FFX.Shards=2
FFX.ShardCpuAffinity=2,3
FFX.IdleStrategy=busy-spin
FFX.PersistMode=async

[SESSION]
BeginString=FIX.4.4
SenderCompID=CLIENT1
TargetCompID=BROKER
SocketConnectHost=10.0.0.10
SocketConnectPort=9876
SocketConnectHost1=10.0.1.10
SocketConnectPort1=9876
DataDictionary=spec/quickfix/FIX44.xml
FFX.Shard=0

[SESSION]
BeginString=FIXT.1.1
DefaultApplVerID=FIX.5.0SP2
SenderCompID=CLIENT1
TargetCompID=VENUE
TransportDataDictionary=spec/quickfix/FIXT11.xml
AppDataDictionary=spec/quickfix/FIX50SP2.xml
SocketConnectHost=10.0.0.20
SocketConnectPort=7001
FFX.Protocol=FIX
FFX.Shard=1
```

## QuickFIX/J-compatible keys

Keys are grouped as QuickFIX/J documents them. All keys below have QuickFIX/J semantics and defaults unless marked otherwise.

| Group | Keys |
|---|---|
| Session identity | `BeginString`, `SenderCompID`, `SenderSubID`, `SenderLocationID`, `TargetCompID`, `TargetSubID`, `TargetLocationID`, `SessionQualifier`, `DefaultApplVerID` |
| Role and schedule | `ConnectionType`, `StartTime`, `EndTime`, `StartDay`, `EndDay`, `Weekdays`, `TimeZone`, `NonStopSession` |
| Validation | `UseDataDictionary`, `DataDictionary`, `TransportDataDictionary`, `AppDataDictionary`, `ValidateIncomingMessage`, `ValidateChecksum`, `ValidateFieldsOutOfOrder`, `ValidateFieldsHaveValues`, `ValidateUserDefinedFields`, `ValidateUnorderedGroupFields`, `AllowUnknownMsgFields`, `CheckCompID`, `CheckLatency`, `MaxLatency` |
| Session behaviour | `HeartBtInt`, `LogonTimeout`, `LogoutTimeout`, `ResetOnLogon`, `ResetOnLogout`, `ResetOnDisconnect`, `RefreshOnLogon`, `SendRedundantResendRequests`, `ResendRequestChunkSize`, `EnableNextExpectedMsgSeqNum`, `PersistMessages`, `TimeStampPrecision`, `TestRequestDelayMultiplier`, `HeartBeatTimeoutMultiplier`, `RejectGarbledMessage` |
| Initiator | `ReconnectInterval`, `SocketConnectHost[n]`, `SocketConnectPort[n]`, `SocketLocalHost`, `SocketLocalPort` |
| Acceptor | `SocketAcceptAddress`, `SocketAcceptPort`, `SocketReuseAddress` |
| Socket | `SocketTcpNoDelay`, `SocketSendBufferSize`, `SocketReceiveBufferSize`, `SocketKeepAlive`, `SocketTrafficClass` |
| Storage and logging | `FileStorePath`, `FileLogPath`, `ScreenLogShowIncoming`, `ScreenLogShowOutgoing`, `ScreenLogShowEvents`, `SLF4JLogEventCategory`, `SLF4JLogIncomingMessageCategory`, `SLF4JLogOutgoingMessageCategory` |
| SSL (mapped to FIXS) | `SocketUseSSL`, `SocketKeyStore`, `SocketKeyStorePassword`, `SocketTrustStore`, `SocketTrustStorePassword`, `KeyManagerFactoryAlgorithm`, `TrustManagerFactoryAlgorithm`, `EnabledProtocols`, `CipherSuites`, `NeedClientAuth`, `UseSNI` |
| JDBC stores and logs (`JdbcDriver`, `JdbcURL`, …) | Recognised. Before an external-store adapter exists, start-up fails with a clear message rather than ignoring them |

**Compatibility rule:** a key QuickFIX/J accepts but FlashFix does not implement is a **start-up error** with an explanation, never silently ignored. A known QuickFIX/J key with identical semantics is never renamed.

## FlashFix extensions (`FFX.` namespace)

| Key | Default | Description |
|---|---|---|
| `FFX.Shards` | 1 | Number of shard threads |
| `FFX.Shard` (session) | round-robin | Shard owning this session |
| `FFX.ShardCpuAffinity` | none | CPU per shard (list) |
| `FFX.ServiceCpuAffinity` | none | CPU for the service thread |
| `FFX.IdleStrategy` | `backoff` | `busy-spin`, `yield`, `backoff`, `blocking` |
| `FFX.Poller` | `selector` | `selector`, `busy-poll`, `blocking` (native pollers post-1.0) |
| `FFX.Protocol` | `FIX` | `FIX` (tagvalue + FIX session) or `FIXP-SBE` |
| `FFX.FixpProfile` | `fixp-generic` | Venue profile for FIXP sessions |
| `FFX.SbeSchema` | generated | SBE schema file for FIXP-SBE sessions |
| `FFX.FixpFlowOutbound` / `FFX.FixpFlowInbound` | `Idempotent` / `Recoverable` | FIXP flow types |
| `FFX.PersistMode` | `async` | `none`, `async`, `sync`, `group` |
| `FFX.SyncIntervalMs` | 10 | Service-thread `force()` interval in async mode |
| `FFX.CheckpointInterval` | 10000 | Journal checkpoint frequency (messages) |
| `FFX.JournalSegmentSize` | 64 MiB | Journal segment file size |
| `FFX.RecvBufferSize` / `FFX.SendBufferSize` | 256 KiB | Per-connection off-heap buffers |
| `MaxMessageSize` (FlashFix-defined) | 64 KiB | Maximum accepted inbound message |
| `FFX.ValidateTypes` | `full` | `full` or `accessed` |
| `FFX.HoldQueueMessages` | 1024 | Out-of-order hold queue during gaps |
| `FFX.WriteCoalescing` | `loop` | `loop` or `immediate` |
| `FFX.WarmUp` | `auto` | `auto` (warm up before sessions start), `off`, or an iteration count |
| `FFX.OnCallbackException` | `disconnect` | `disconnect` the session or `halt` the process |
| `FFX.AppDispatch` | `inline` | `inline` (shard thread) or `queue` (application thread) |
| `FFX.ReconnectBackoffMax` | = ReconnectInterval | Upper bound of exponential back-off |
| `FFX.SlowConsumerTimeoutMs`, `FFX.SlowConsumerPolicy` | 1000, `flag` | Back-pressure policy |
| `FFX.Tls*`, `FFX.AllowedRemoteAddresses`, `FFX.Max*` | see [Security](12-security.md) | Security limits |
| `FFX.Admin.Listen` | `127.0.0.1:7091` | Admin endpoint ([Observability](15-observability-and-metrics.md#admin-interface)) |
| `FFX.Metrics.Listen` | disabled | Prometheus endpoint |
| `FFX.Jmx` | `Y` | Register session and engine MBeans |
| `FFX.Jfr` | `Y` | Emit JFR events for session lifecycle (never per message) |

Values support **substitution**: `${env:NAME}`, `${file:/path}` (secret files) and `${section:DEFAULT.Key}`.

## Validation

Configuration is validated completely at start-up, before any thread starts (FR-CFG-02):

- **Unknown keys** produce an error with a "did you mean …?" suggestion (edit distance). `FFX.AllowUnknownKeys=Y` downgrades this to a warning, for files shared with other engines.
- **Types and ranges**: times parse as `HH:MM:SS`, ports are in range, multipliers are positive, buffer sizes are at least 2 × `MaxMessageSize`, and the total off-heap budget fits `-XX:MaxDirectMemorySize` (checked at start-up).
- **Cross-field rules**: an initiator needs `SocketConnectHost/Port`; an acceptor needs `SocketAcceptPort`; FIXT needs `DefaultApplVerID` and a transport dictionary; `FFX.Protocol=FIXP-SBE` needs an SBE schema; no duplicate SessionIDs; shards in range; CPU affinities do not overlap.
- Errors report the file, line, section and key: `sessions.cfg:42 [SESSION CLIENT1->VENUE] HeartBtInt: must be > 0 (got "0")`.
- `ffxadmin config check sessions.cfg` runs the same validation offline (CI-friendly).

## Programmatic configuration (FR-CFG-03)

```java
Settings settings = Settings.builder()
    .defaults(d -> d
        .heartbeatInterval(Duration.ofSeconds(30))
        .storePath(Path.of("/var/lib/ffx"))
        .persistMode(PersistMode.ASYNC))
    .session("FIX.4.4", "CLIENT1", "BROKER", s -> s
        .initiator()
        .connect("10.0.0.10", 9876).failover("10.0.1.10", 9876)
        .dictionary(Path.of("spec/quickfix/FIX44.xml"))
        .shard(0))
    .build();             // throws SettingsException with all problems listed; same validation as files
```

Configuration runs once at start-up, so the builder may allocate freely (lambdas, `Duration`, `Path`). Nothing from it is touched on the hot path.

The builder and the file parser produce the same immutable `Settings` object, so there is one validation path.

## Dynamic sessions (FR-SES-11)

Acceptors may define **session templates** that match incoming Logons by pattern and create sessions on the fly:

```ini
[SESSION]
ConnectionType=acceptor
BeginString=FIX.4.4
SenderCompID=VENUE
TargetCompID=*           # any counterparty
FFX.DynamicSession=Y
FFX.DynamicAllowList=/etc/ffx/allowed-compids.txt
FFX.Shard=auto           # least-loaded shard
```

Dynamically created sessions get their own journal directories and appear in the admin interface like static ones. Their memory comes from a pre-reserved per-shard budget (`FFX.DynamicSessionsMax`), preserving the no-allocation rule after warm-up.

## Runtime changes

Settings are immutable while a session is running. The admin interface supports a small set of safe runtime operations: logon, logout, reset, set sequence numbers, enable or disable a session, and adjust log levels. Adding or removing static sessions requires a restart in 1.0; hot reload of the session list is a post-1.0 candidate.
