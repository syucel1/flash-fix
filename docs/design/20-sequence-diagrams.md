# Sequence Diagram Catalogue

> **Status:** draft v2 (Java rework, design commit 12)\
> **Satisfies:** illustrates FR-SES-03..07, FR-STO-01..04, FR-API-03, FR-OBS-04, FR-BIN-03

This page collects the important runtime interactions in one place. Each diagram names the TuringFix components involved, so it can be read alongside the [Architecture Overview](04-architecture-overview.md#component-interactions). Connection set-up (initiator and acceptor) is on [Connections: Initiator and Acceptor](19-connections-initiator-acceptor.md).

| # | Scenario | Shows |
|---|---|---|
| 1 | [Order round trip](#order-round-trip) | Full hot path: NewOrderSingle out, ExecutionReport in |
| 2 | [Sending from another thread](#sending-from-another-thread) | MPSC hand-off, sequence numbers assigned on the shard |
| 3 | [Heartbeat and TestRequest](#heartbeat-and-testrequest) | Liveness, and timeout leading to disconnect |
| 4 | [Inbound gap and recovery](#inbound-gap-and-recovery) | ResendRequest, hold queue, gap fill |
| 5 | [Answering a ResendRequest](#answering-a-resendrequest) | Journal lookup, gap-fill runs, PossDup, DoNotSend |
| 6 | [Logon with NextExpectedMsgSeqNum](#logon-with-nextexpectedmsgseqnum) | Implicit resend on reconnect (tag 789) |
| 7 | [Sequence reset by operator](#sequence-reset-by-operator) | Admin command → shard → SequenceReset-Reset |
| 8 | [Graceful logout at schedule end](#graceful-logout-at-schedule-end) | Logout handshake, archive and reset |
| 9 | [Crash and restart recovery](#crash-and-restart-recovery) | Journal recovery, then counterparty-driven resend |
| 10 | [Logging and metrics pipeline](#logging-and-metrics-pipeline) | Shard → SPSC → service thread → files and endpoints |
| 11 | [Back-pressure and slow consumer](#back-pressure-and-slow-consumer) | Watermarks, Backpressure errors, slow-consumer policy |
| 12 | [FIXP retransmission and NotApplied](#fixp-retransmission-and-notapplied) | Recoverable and idempotent flows |

## Order round trip

```mermaid
sequenceDiagram
    autonumber
    participant APP as Application
    participant ENC as Encoder / template
    participant FSM as Session FSM
    participant J as Journal
    participant RX as Poller / channel
    participant CP as Counterparty
    participant DEC as Framer + decoder
    APP->>FSM: send(NewOrderSingle builder)
    FSM->>ENC: stamp 34 (seq), 52 (time), 49/56
    ENC->>ENC: render slots, BodyLength, CheckSum
    ENC->>J: copy into mapped journal segment (no syscall)
    ENC->>RX: channel.write()
    RX->>CP: 35=D …
    CP-->>RX: 35=8 ExecutionReport (New)
    RX->>DEC: bytes in receive ring
    DEC->>DEC: frame, SWAR tokenize, validate
    DEC->>FSM: MessageView (zero-copy)
    FSM->>FSM: seq == expected → advance
    FSM->>APP: from_app(ExecutionReport)
    APP->>APP: dispatch → on(ExecutionReport&)
    CP-->>RX: 35=8 ExecutionReport (Fill)
    RX->>DEC: …
    DEC->>FSM: view
    FSM->>APP: from_app(ExecutionReport)
```

## Sending from another thread

```mermaid
sequenceDiagram
    autonumber
    participant T as Strategy thread
    participant Q as MPSC send ring
    participant SH as Shard loop
    participant FSM as Session FSM
    participant RX as Channel
    T->>T: encode body into a claimed ring slot (no header yet)
    T->>Q: commit slot (publish length)
    T-->>T: returns SendTicket (non-blocking)
    loop every loop iteration
        SH->>Q: drain
    end
    Q->>FSM: body + session handle
    FSM->>FSM: assign MsgSeqNum, stamp header and trailer
    FSM->>RX: journal + channel.write()
    opt on_sent subscribed
        FSM-->>T: on_sent(ticket, seq) via SPSC
    end
```

## Heartbeat and TestRequest

```mermaid
sequenceDiagram
    autonumber
    participant TW as Timing wheel
    participant FSM as Session FSM
    participant CP as Counterparty
    Note over FSM,CP: HeartBtInt = 30 s
    TW->>FSM: outbound idle 30 s
    FSM->>CP: Heartbeat (0)
    TW->>FSM: inbound idle 30 s × (1 + delay multiplier)
    FSM->>CP: TestRequest (1, 112=TEST-42)
    alt counterparty alive
        CP-->>FSM: Heartbeat (0, 112=TEST-42)
        FSM->>FSM: clear pending test, re-arm timers
    else no reply within timeout
        TW->>FSM: heartbeat timeout
        FSM->>CP: Logout (58=heartbeat timeout)
        FSM->>FSM: disconnect, on_logout(reason)
    end
```

## Inbound gap and recovery

```mermaid
sequenceDiagram
    autonumber
    participant CP as Counterparty
    participant FSM as Session FSM
    participant HQ as Hold queue
    participant APP as Application
    Note over FSM: expected inbound seq = 5
    CP->>FSM: 35=8, 34=7
    FSM->>FSM: gap detected (5..6 missing)
    FSM->>HQ: copy message 7
    FSM->>CP: ResendRequest (7=5, 16=0)
    Note over FSM: state Resending (outbound traffic continues)
    CP->>FSM: SequenceReset-GapFill (34=5, 43=Y, 123=Y, 36=6)
    FSM->>FSM: expected = 6 (admin message 5 skipped)
    CP->>FSM: 35=8, 34=6, 43=Y, 122=orig time
    FSM->>APP: from_app(ExecutionReport, PossDup)
    FSM->>FSM: expected = 7, gap closed
    HQ->>FSM: replay held message 7
    FSM->>APP: from_app(ExecutionReport)
    FSM->>FSM: expected = 8, state Active
```

## Answering a ResendRequest

```mermaid
sequenceDiagram
    autonumber
    participant CP as Counterparty
    participant FSM as Session FSM
    participant J as Journal (index)
    participant APP as Application
    CP->>FSM: ResendRequest (7=100, 16=0)
    FSM->>J: range 100 … latest (O(1) index per seq)
    J-->>FSM: 100 Heartbeat, 101 Heartbeat, 102 NewOrderSingle, 103 OrderCancelRequest
    FSM->>CP: SequenceReset-GapFill (34=100, 36=102, 43=Y)
    FSM->>APP: to_app(102 NewOrderSingle, PossDup)
    APP-->>FSM: Proceed
    FSM->>CP: 102 resent (43=Y, 122=original 52, new 52)
    FSM->>APP: to_app(103 OrderCancelRequest, PossDup)
    APP-->>FSM: DoNotSend (stale)
    FSM->>CP: SequenceReset-GapFill (34=103, 36=104, 43=Y)
    Note over FSM: messages queued during the resend are sent after it, keeping order
```

## Logon with NextExpectedMsgSeqNum

```mermaid
sequenceDiagram
    autonumber
    participant US as TuringFix (initiator)
    participant CP as Counterparty
    Note over US: next outbound = 51, last sent 50<br/>counterparty only received up to 47
    US->>CP: Logon (34=51, 789=…)
    CP-->>US: Logon (789=48)
    US->>US: 789 (48) < next outbound (51) → implicit resend from 48
    US->>CP: resend 48 … 50 (PossDup / GapFill as needed)
    Note over US,CP: no explicit ResendRequest round trip is needed
```

## Sequence reset by operator

```mermaid
sequenceDiagram
    autonumber
    participant OP as Operator (tfxadmin)
    participant ADM as Admin server (service thread)
    participant SH as Owning shard / FSM
    participant J as Journal
    participant CP as Counterparty
    OP->>ADM: set-seq S sender=1000
    ADM->>ADM: authorise, validate
    ADM->>SH: command via control ring
    SH->>CP: SequenceReset-Reset (36=1000)
    SH->>J: SEQ_RESET record, state page updated
    SH-->>ADM: result (old → new)
    ADM-->>OP: OK, next sender 1000
```

## Graceful logout at schedule end

```mermaid
sequenceDiagram
    autonumber
    participant TW as Timing wheel / schedule
    participant FSM as Session FSM
    participant CP as Counterparty
    participant APP as Application
    participant J as Journal
    TW->>FSM: EndTime reached
    FSM->>CP: Logout (5)
    CP-->>FSM: Logout (5)
    FSM->>FSM: disconnect after flush (or LogoutTimeout)
    FSM->>APP: on_logout(ScheduleEnd)
    Note over FSM,J: next StartTime (new session period)
    TW->>FSM: StartTime reached
    FSM->>J: archive journal set, reset sequence numbers to 1
    FSM->>FSM: initiator connects, Logon (34=1)
```

## Crash and restart recovery

```mermaid
sequenceDiagram
    autonumber
    participant P as Process (before crash)
    participant J as Journal + state page
    participant R as Restarted process
    participant CP as Counterparty
    P->>J: append OUT 200, 201 (writes into mapped pages = page cache)
    P--xP: SIGKILL (page cache survives)
    R->>J: open state page, verify magic + CRC
    R->>J: scan from last checkpoint, verify record CRCs
    J-->>R: last valid OUT seq = 201, next target = 340
    R->>R: next sender = 202, rebuild index
    R->>CP: Logon (34=202)
    CP-->>R: Logon (34=345)
    R->>CP: ResendRequest (7=340, 16=0)
    CP-->>R: 340 … 344 resent (PossDup) or gap-filled
    Note over R,CP: outbound gaps are recovered by the counterparty's ResendRequest, answered from the journal
```

## Logging and metrics pipeline

```mermaid
sequenceDiagram
    autonumber
    participant SH as Shard (hot path)
    participant LR as SPSC log ring
    participant SV as Service thread
    participant F as Log files
    participant PR as Prometheus / admin
    SH->>LR: record {type, session, ts, bytes} (one buffer copy)
    SH->>SH: counters (plain stores), latency sample (nanoTime)
    alt ring full
        SH->>SH: drop record, ++tfx_log_dropped_total
    end
    loop every few ms
        SV->>LR: drain records
        SV->>F: binary segment + QuickFIX-style text (passwords masked)
        SV->>SH: read counters, swap histogram buffers
    end
    PR->>SV: GET /metrics
    SV-->>PR: counters, gauges, p50 … p99.99
```

## Back-pressure and slow consumer

```mermaid
sequenceDiagram
    autonumber
    participant APP as Application
    participant FSM as Session FSM
    participant SR as Send ring
    participant RX as Channel
    participant CP as Slow counterparty
    APP->>FSM: send(msg)
    FSM->>SR: encode
    SR->>RX: channel.write() accepts only part (kernel buffer full)
    RX-->>SR: tail kept, arm writable
    APP->>FSM: send(msg) …
    FSM->>SR: encode behind the tail
    SR-->>FSM: above high watermark
    FSM-->>APP: Error::Backpressure (retry / drop / queue)
    Note over SR,CP: above watermark for SlowConsumerTimeoutMs
    FSM->>FSM: flag slow consumer (metric + event)
    alt policy = disconnect
        FSM->>CP: Logout (58=slow consumer) and disconnect
    end
    CP-->>RX: window opens, writable
    RX->>SR: flush, drop below low watermark, resume
```

## FIXP retransmission and NotApplied

```mermaid
sequenceDiagram
    autonumber
    participant C as Client (TuringFix)
    participant S as Server (venue)
    Note over C,S: Server → client flow: Recoverable · Client → server flow: Idempotent
    S->>C: Sequence (NextSeqNo=500)
    S->>C: ExecutionReport (implicit 500)
    S--xC: ExecutionReport (501) lost on a broken connection
    C->>S: Establish (same session UUID, NextSeqNo=…)
    S-->>C: EstablishmentAck
    S->>C: Sequence (NextSeqNo=503)
    C->>C: gap 501–502 detected
    C->>S: RetransmitRequest (FromSeqNo=501, Count=2)
    S-->>C: Retransmission (NextSeqNo=501, Count=2)
    S-->>C: ExecutionReport 501, 502
    Note over C,S: client → server (idempotent)
    C->>S: Sequence (NextSeqNo=80), NewOrderSingle 80, 81
    S->>S: 80 lost in a failover
    S-->>C: NotApplied (FromSeqNo=80, Count=1)
    C->>C: application decides: re-send order as new or drop
```
