# Connections: Initiator and Acceptor

> **Status:** draft v2 (Java rework, design commit 12)\
> **Satisfies:** FR-SES-02, FR-SES-08, FR-SES-11, FR-TRN-01, FR-TRN-03, NFR-DET-02

Every FIX session starts with a TCP connection. An **initiator** (connector) dials out, usually from the buy side. An **acceptor** listens, usually at a broker or venue. Both follow one rule: **slow or blocking work (DNS, connect, TLS handshake, accept, identifying the counterparty) happens on the service thread**. A shard receives a ready-to-use socket and never blocks.

## Roles at a glance

| | Initiator (connector) | Acceptor |
|---|---|---|
| Who opens TCP | TuringFix | Counterparty |
| Who sends the first Logon | TuringFix | Counterparty; TuringFix replies |
| Session known before connect? | Yes (from configuration) | Only after reading the Logon (CompIDs) |
| Where the channel is born | Service thread (`Connector`) | Service thread (`Listener`) |
| Hand-over to shard carries | `SocketChannel` (+ `SSLEngine`) | `SocketChannel` (+ `SSLEngine`) + **already-read Logon bytes** |
| Failure handling | Failover list, reconnect back-off | Close silently, rate limits, allowlists |
| QuickFIX/J equivalent | `SocketInitiator` | `SocketAcceptor` |

## Initiator (connector)

### Components

```mermaid
flowchart LR
    subgraph SH["Shard thread"]
      SCH["Schedule check<br/>(in session window?)"]
      FSM["FixSession FSM<br/>state: Disconnected"]
      RT["Reconnect timer<br/>(timing wheel)"]
      RX["Reactor"]
    end
    subgraph SV["Service thread"]
      Q["Connect queue"]
      DNS["Resolver<br/>(cached, async)"]
      FO["Failover iterator<br/>host[0], host[1], …"]
      CN["Non-blocking SocketChannel.connect<br/>+ socket options"]
      TLS["TLS handshake<br/>(SSLEngine)"]
      HO["Hand-over"]
    end
    SCH --> FSM
    RT --> FSM
    FSM -.->|"SPSC: connect(S)"| Q
    Q --> DNS --> FO --> CN --> TLS --> HO
    CN -->|"refused / timeout"| FO
    FO -->|"list exhausted"| BK["Report failure"]
    BK -.->|"control ring: failed(S)"| FSM
    HO -.->|"control ring: channel(S, SSLEngine?)"| RX
    RX -->|"on_connected"| FSM
```

### Connection state chart

```mermaid
stateDiagram-v2
    [*] --> Idle
    Idle --> Requested: in schedule and disconnected
    Requested --> Resolving: service thread picks request
    Resolving --> Connecting: address for host[i]
    Connecting --> TlsHandshake: TCP up and TLS enabled
    Connecting --> HandedOver: TCP up and plain TCP
    TlsHandshake --> HandedOver: handshake OK (SSLEngine ready)
    Connecting --> NextHost: refused / timeout
    TlsHandshake --> NextHost: certificate or handshake error
    NextHost --> Resolving: more hosts
    NextHost --> Backoff: all hosts tried
    Backoff --> Requested: ReconnectInterval × backoff (with jitter)
    HandedOver --> LogonSent: shard adopts channel and sends Logon
    LogonSent --> Active: Logon acknowledged
    LogonSent --> Backoff: LogonTimeout / Logout / bad Logon
    Active --> Backoff: disconnect, if still in schedule
    Active --> Idle: logout at schedule end
```

### Sequence: connect, TLS and logon

```mermaid
sequenceDiagram
    autonumber
    participant APP as Application
    participant SH as Shard (session FSM)
    participant SV as Service thread (connector)
    participant NET as Network
    participant CP as Counterparty (acceptor)
    SH->>SV: connect request (session S, host list)
    SV->>SV: resolve host[0] (cached)
    SV->>NET: non-blocking connect()
    NET->>CP: TCP SYN
    CP-->>NET: SYN-ACK
    NET-->>SV: writable (connected)
    opt FIXS / TLS enabled
        SV->>CP: TLS ClientHello
        CP-->>SV: ServerHello, certificate
        SV->>SV: verify chain + hostname (SSLEngine handshake done)
    end
    SV->>SH: hand-over (SocketChannel, SSLEngine) via control ring
    SH->>APP: to_admin(Logon) — add Username / Password
    APP-->>SH: Proceed
    SH->>CP: Logon (34=next, 108=HeartBtInt, 141?, 789?)
    CP-->>SH: Logon reply
    SH->>SH: validate reply, sequence checks
    SH->>APP: on_logon(session)
    Note over SH,CP: Active: heartbeats armed, application traffic flows
```

### Sequence: failover and reconnect back-off

```mermaid
sequenceDiagram
    autonumber
    participant SH as Shard (session FSM)
    participant SV as Service thread (connector)
    participant P as Primary 10.0.0.10
    participant B as Backup 10.0.1.10
    SH->>SV: connect request
    SV->>P: connect()
    P--xSV: refused / timeout
    SV->>B: connect() (next host in list)
    B--xSV: timeout
    SV-->>SH: failed (all hosts tried)
    SH->>SH: arm reconnect timer: interval × 2^attempt, capped, ± jitter
    Note over SH: Disconnected, metric tfx_disconnects_total (connect_failed)
    SH->>SV: connect request (timer fired)
    SV->>P: connect()
    P-->>SV: connected
    SV->>SH: hand-over
    SH->>P: Logon
```

## Acceptor

### Components

```mermaid
flowchart LR
    subgraph NETW["Network"]
      C1["Counterparty A"]
      C2["Counterparty B"]
      CX["Unknown peer"]
    end
    subgraph SV["Service thread"]
      L["Listener<br/>SocketAcceptPort"]
      G1["Gate 1: limits<br/>max pending, per-IP rate"]
      G2["Gate 2: source IP allowlist"]
      T["TLS handshake<br/>client cert → identity"]
      PK["Peek buffer<br/>read until 1st full message<br/>(LogonTimeout, size cap)"]
      M["Session matcher<br/>static registry +<br/>dynamic templates"]
      G3["Gate 3: identity checks<br/>CompIDs ↔ cert, duplicate session"]
      HO["Hand-over"]
    end
    subgraph SHS["Shards"]
      S0["Shard 0<br/>sessions …"]
      S1["Shard 1<br/>sessions …"]
    end
    C1 & C2 & CX --> L --> G1 --> G2 --> T --> PK --> M --> G3 --> HO
    G1 -->|"reject"| X["close()"]
    G2 -->|"reject"| X
    M -->|"no match"| X
    G3 -->|"reject"| X
    HO -.->|"socket + pre-read Logon bytes"| S0
    HO -.-> S1
```

Rules:
- Nothing is sent to a peer that has not been identified. Unknown CompIDs, a bad source IP or a malformed first message cause a silent `close()`, as the FIX session specification recommends.
- Only one connection per session at a time. A second Logon for a session that is already connected is rejected (`close()`, event logged). The existing session is unaffected.
- The peek buffer holds at most `MaxMessageSize` bytes and waits at most `LogonTimeout`, which limits the cost of slow-loris style connections.

### Sequence: accept, identify and hand over

```mermaid
sequenceDiagram
    autonumber
    participant CP as Counterparty (initiator)
    participant L as Listener (service thread)
    participant M as Session matcher
    participant SH as Owning shard (session FSM)
    participant APP as Application
    CP->>L: TCP connect
    L->>L: gates: pending limit, per-IP rate, IP allowlist
    opt FIXS / TLS
        CP->>L: TLS handshake (optional client certificate)
        L->>L: SSLEngine handshake complete
    end
    CP->>L: Logon (49=CP, 56=US, 34=n, 108=30)
    L->>L: frame first message (peek buffer)
    L->>M: lookup (BeginString, 56→Sender, 49→Target, sub/location IDs)
    M-->>L: session S on shard 1
    L->>SH: hand-over (SocketChannel, SSLEngine, Logon bytes)
    SH->>SH: on_connected, then on_message(Logon) from pre-read bytes
    SH->>APP: from_admin(Logon) — check credentials
    APP-->>SH: Proceed
    SH->>CP: Logon reply (108, 141 echoed if reset)
    SH->>APP: on_logon(session)
```

### Sequence: rejection paths

```mermaid
sequenceDiagram
    autonumber
    participant CP as Counterparty
    participant L as Listener (service thread)
    participant SH as Owning shard
    participant APP as Application
    rect rgba(239,68,68,0.10)
    Note over CP,L: Unknown counterparty
    CP->>L: Logon (49=UNKNOWN)
    L->>L: no static or dynamic session matches
    L--xCP: close() without reply, event "unknown session"
    end
    rect rgba(234,179,8,0.10)
    Note over CP,L: Session already connected
    CP->>L: Logon (49=A) while A is active
    L--xCP: close(), existing session unaffected
    end
    rect rgba(99,102,241,0.10)
    Note over CP,APP: Application rejects credentials
    CP->>L: Logon (49=A, 554=****)
    L->>SH: hand-over
    SH->>APP: from_admin(Logon)
    APP-->>SH: RejectLogon("bad credentials")
    SH->>CP: Logout (58=bad credentials)
    SH--xCP: disconnect after flush
    end
```

### Sequence: dynamic session creation

```mermaid
sequenceDiagram
    autonumber
    participant CP as New counterparty
    participant L as Listener
    participant M as Session matcher
    participant R as Session registry
    participant SH as Least-loaded shard
    CP->>L: Logon (49=NEWFIRM, 56=VENUE)
    L->>M: lookup
    M->>M: no static session, template "VENUE ← *" matches
    M->>M: check allowlist file for NEWFIRM
    M->>R: create session from template (budgeted memory)
    R->>R: open journal dir, map state page
    R-->>M: session S' on shard 0
    M->>SH: hand-over (SocketChannel, Logon bytes)
    SH->>CP: Logon reply
```

## FIXP connections

FIXP (binary stack) uses the same connector and listener. The differences:

- The first message is **Negotiate** (new logical session) or **Establish** (re-binding an existing session UUID) instead of Logon. The matcher identifies the session by the credentials and the session UUID.
- A logical FIXP session may **outlive TCP connections**. A reconnect re-Establishes the same UUID and continues the sequence. The registry keeps the FIXP session alive across hand-overs.
- Sequence diagrams for Negotiate, Establish and retransmission are in [Binary Stack](10-binary-stack-sbe-sofh-fixp.md#session-messages-and-lifecycle) and the [Sequence Diagram Catalogue](20-sequence-diagrams.md#fixp-retransmission-and-notapplied).
