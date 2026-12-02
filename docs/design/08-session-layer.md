# Session Layer

> **Status:** draft v2 (Java rework, design commit 13)\
> **Satisfies:** FR-SES-01..12, G1, G5

The session layer (`tfx_session`) implements the FIX session protocol for BeginStrings FIX.4.0–FIX.4.4 and FIXT.1.1: logon, heartbeats, sequence numbers, gap detection, resends and logout. Correctness here matters more than anywhere else, because a session-layer bug loses or duplicates orders. The design optimises for **verifiability**.

## Design principle: a sans-I/O state machine

`FixSession` performs no I/O, reads no clocks and allocates nothing (no objects per event, so no garbage). It consumes **events** and produces **actions**:

```java
// io.turingfix.session — one instance per session, owned by a shard; no allocation per call
public final class FixSession {
    public void onConnected   (long nowNanos, ActionSink out);
    public void onDisconnected(long nowNanos, int disconnectReason, ActionSink out);
    public void onMessage     (MessageView m, long nowNanos, ActionSink out);
    public void onTimer       (int timerId, long nowNanos, ActionSink out);
    public long send          (MessageWriter body, long nowNanos, ActionSink out); // ≥ 0: MsgSeqNum; < 0: Status
    public void admin         (AdminCommand c, long nowNanos, ActionSink out);
    public SessionState state();
}

// Actions are written into a reusable, array-backed sink — not allocated as objects.
public interface ActionSink {
    void sendAdmin(int msgTypeCode, MessageWriter w);
    void sendApp(long seqNum, int offset, int length);
    void resend(long fromSeq, long toSeq);
    void deliverApp(MessageView m);
    void deliverAdmin(MessageView m);
    void disconnect(int reason);
    void armTimer(int timerId, long deadlineNanos);
    void cancelTimer(int timerId);
    void persistSequence(long nextSender, long nextTarget);
    void resetStore();
    void notify(int event);                          // onLogon, onLogout, …
}
```

The engine shard feeds events in and executes actions (write bytes, call the application, arm timers, persist). This separation means:

- Every ISO 3531-3 test case is a **deterministic script** of events and expected actions. It runs in microseconds without sockets ([Testing and Compliance](16-testing-and-compliance.md)).
- The same state machine runs under the real transport, a simulated network with fault injection, and a model checker (exhaustive exploration of small state spaces).
- Branch coverage of the session layer can realistically reach 100%.

## Session identity

A session is identified by `SessionID`:

| Component | Tag | Required |
|---|---|---|
| BeginString | 8 | ✓ |
| SenderCompID | 49 | ✓ |
| SenderSubID | 50 | optional |
| SenderLocationID | 142 | optional |
| TargetCompID | 56 | ✓ |
| TargetSubID | 57 | optional |
| TargetLocationID | 143 | optional |
| SessionQualifier | — (config only) | optional, distinguishes sessions with identical IDs |

`CheckCompID=Y` (default) verifies that every inbound message's 49/56 (and sub/location IDs if configured) match the reversed session ID. A mismatch triggers Reject reason 9 followed by Logout, per the specification.

## State machine

```mermaid
stateDiagram-v2
    [*] --> Disconnected
    Disconnected --> Connecting: initiator, in schedule
    Connecting --> LogonSent: TCP connected / send Logon
    Connecting --> Disconnected: connect failed / arm reconnect
    Disconnected --> AwaitingLogon: acceptor socket handed to shard
    AwaitingLogon --> Active: valid Logon received / reply Logon
    AwaitingLogon --> Disconnected: LogonTimeout or invalid Logon
    LogonSent --> Active: Logon ack received
    LogonSent --> Disconnected: LogonTimeout / Logout / bad Logon
    Active --> Resending: inbound gap detected / ResendRequest sent
    Resending --> Active: gap filled
    Active --> LogoutSent: app/admin/schedule logout
    Resending --> LogoutSent: logout requested
    Active --> LogoutReceived: Logout received / reply Logout
    LogoutSent --> Disconnected: Logout ack or LogoutTimeout
    LogoutReceived --> Disconnected: after reply flushed
    Active --> Disconnected: socket error / heartbeat timeout / fatal violation
```

`Resending` is a sub-state of `Active`: outbound application traffic continues while inbound recovery is in progress. That matches the specification, which recovers each direction independently.

## Sequence numbers

Each session keeps `next_sender_seq` (outbound) and `next_target_seq` (expected inbound). Both are persisted ([Persistence and Recovery](09-persistence-and-recovery.md)).

### Inbound MsgSeqNum(34) handling

| Condition | Action |
|---|---|
| `seq == expected` | Process; `expected += 1` |
| `seq > expected` (gap) | Send ResendRequest(7=`expected`, 16=0, or 999999 for FIX.4.0/4.1); enter `Resending`; hold the message (see below). Logon and SequenceReset are still processed |
| `seq < expected`, PossDupFlag(43)≠Y | **Fatal**: send Logout with Text "MsgSeqNum too low, expecting X but received Y", then disconnect |
| `seq < expected`, PossDupFlag=Y, OrigSendingTime(122) missing | Reject reason 1 (required tag missing, 122); `expected` unchanged |
| `seq < expected`, PossDupFlag=Y, OrigSendingTime > SendingTime | Reject reason 10, then Logout |
| `seq < expected`, PossDupFlag=Y, otherwise | Ignore (duplicate already processed) |
| SequenceReset(4), GapFillFlag(123)=Y, NewSeqNo(36) > expected | `expected = NewSeqNo` (only if `seq` is in sequence; otherwise a gap is handled first) |
| SequenceReset(4), Reset mode (123≠Y) | `expected = NewSeqNo` **regardless of MsgSeqNum**. NewSeqNo < expected → Reject reason 5 |
| Message rejected at session level (Reject sent) | Still consumes its sequence number (`expected += 1`) |
| Garbled message (bad checksum or length) | Dropped by the framer; `expected` unchanged |

**Hold queue.** Messages received above a gap are copied into a bounded per-session hold queue (default 1,024 messages / 4 MiB, copied into a preallocated off-heap region owned by the session). When the gap closes they are replayed in order without a second resend round-trip, matching QuickFIX/J behaviour. If the hold queue overflows, held messages are discarded; the counterparty resends them anyway, because the ResendRequest asked for everything up to infinity.

**Chunked resends.** `ResendRequestChunkSize=N` (QuickFIX/J key) requests large gaps in chunks of N. `SendRedundantResendRequests=N` suppresses a new ResendRequest while one is outstanding for an overlapping range.

### Outbound resend handling (answering a ResendRequest)

On ResendRequest(2) for `[begin, end]` (`end`=0 or 999999 means "to the latest"):

1. Fetch stored messages for the range from the journal (O(1) index lookup per message).
2. Walk the range in order:
   - A **run of admin messages** (or missing or expired messages) becomes **one** SequenceReset-GapFill: MsgSeqNum = first of run, NewSeqNo = last + 1, PossDupFlag=Y.
   - **Application messages** are offered to the application's `toApp(message, possDup=true)`. If the application returns `DoNotSend` (for example a stale order), the message joins the gap-fill run; otherwise it is resent with PossDupFlag=Y, OrigSendingTime = original 52 and a fresh SendingTime.
3. Resends are paced by back-pressure: the resend cursor yields when the send ring is full and continues on the next writable event, so a huge resend cannot starve other sessions.
4. New outbound application messages queued during a resend are sent **after** the resend completes, preserving sequence order on the wire.

## Admin messages

| Message | Sent when | Received handling |
|---|---|---|
| **Logon (A)** | Initiator on connect; acceptor in reply | Validate CompIDs, HeartBtInt(108)>0, EncryptMethod(98)=0, DefaultApplVerID(1137) on FIXT; handle ResetSeqNumFlag(141) and NextExpectedMsgSeqNum(789); application `fromAdmin` may reject (RejectLogon) |
| **Heartbeat (0)** | No outbound traffic for HeartBtInt; in reply to TestRequest (echo TestReqID(112)) | Refreshes inbound liveness; a matching TestReqID clears the pending test |
| **TestRequest (1)** | No inbound traffic for HeartBtInt × (1 + `TestRequestDelayMultiplier`) | Reply with Heartbeat carrying TestReqID |
| **ResendRequest (2)** | Inbound gap detected | See [outbound resend handling](#outbound-resend-handling-answering-a-resendrequest) |
| **Reject (3)** | Session-level violation in an inbound message | Delivered to `fromAdmin`; counted; no state change |
| **SequenceReset (4)** | GapFill during resends; Reset on admin command | See inbound table |
| **Logout (5)** | Schedule end, admin command, app request, fatal violation | Reply Logout (if not initiated by us), then disconnect after flush |

Logon details:

- **ResetSeqNumFlag(141)=Y**: both sides reset to 1. The receiver must echo 141=Y in its Logon reply. Controlled by `ResetOnLogon`, `ResetOnLogout` and `ResetOnDisconnect` (QuickFIX keys).
- **NextExpectedMsgSeqNum(789)** (FIX.4.4+ and FIXT; `SendNextExpectedMsgSeqNum=Y`): the Logon states which sequence number the sender expects next. A receiver whose own next sender sequence number is higher treats this as an implicit ResendRequest from 789, and resends **after** completing the Logon exchange. A value higher than what was actually sent is a fatal error (Logout).
- **Logon with seq > expected**: process the Logon first, then send a ResendRequest for the gap.
- **Logon with seq < expected** and no reset flag: fatal (Logout, disconnect).
- **Authentication**: Username(553), Password(554) and NewPassword(925) are available to `fromAdmin`/`toAdmin`. The application decides; TuringFix never logs these values ([Security](12-security.md)).

## Timers and liveness

| Timer | Default | Behaviour |
|---|---|---|
| Outbound heartbeat | HeartBtInt | Reset on every message sent; on expiry send Heartbeat |
| Inbound test request | HeartBtInt × (1 + TestRequestDelayMultiplier) | Reset on every message received; on expiry send TestRequest |
| Inbound timeout | test-request time + HeartBtInt × `HeartBeatTimeoutMultiplier` | On expiry with the test unanswered: Logout(Text="heartbeat timeout") and disconnect |
| LogonTimeout | 10 s | No Logon reply → disconnect |
| LogoutTimeout | 2 s | No Logout reply → disconnect |
| ReconnectInterval | 30 s | Initiator reconnect, with optional back-off and failover across `SocketConnectHost<n>` |

Timers live on the shard's timing wheel. The state machine requests `ArmTimer`/`CancelTimer` actions and never touches the wheel directly. Multipliers default to QuickFIX/J's values for drop-in behaviour.

## Latency check

With `CheckLatency=Y`, the SendingTime(52) of each inbound message must be within `MaxLatency` seconds (default 120) of the local wall clock. Violation sends Reject reason 10 followed by Logout (QuickFIX/J semantics). The check uses the cached loop timestamp, so it costs nothing extra.

## Schedules (FR-SES-06)

A session is **in session** only inside its configured window:

- Daily window: `StartTime`, `EndTime` (`HH:MM:SS`), in `TimeZone` (IANA name; default UTC). Windows spanning midnight are supported.
- Weekly window: `StartDay`, `EndDay`. `NonStopSession=Y` disables windows entirely.
- `LogonTime`/`LogoutTime` restrict when logon is attempted inside the session window (QuickFIX/J).
- **Leaving** the window: send Logout and disconnect. **Entering a new window** (a new session period) resets sequence numbers and archives the journal, unless `NonStopSession=Y`.
- Schedule evaluation is pure, given `(config, now)`. It is computed with a precompiled time-zone transition table (no `localtime` calls on shards) and tested across DST transitions with a simulated clock.

## FIX version profiles

Differences between versions are captured as **profile flags**, not code forks:

| Behaviour | 4.0 | 4.1 | 4.2 | 4.3 | 4.4 | FIXT.1.1 |
|---|---|---|---|---|---|---|
| ResendRequest "infinity" EndSeqNo | 999999 | 999999 | 0 | 0 | 0 | 0 |
| SessionRejectReason(373) on Reject | — | — | ✓ | ✓ | ✓ | ✓ |
| BusinessMessageReject(j) | — | — | ✓ | ✓ | ✓ | ✓ |
| ResetSeqNumFlag(141) | — | ✓ | ✓ | ✓ | ✓ | ✓ |
| NextExpectedMsgSeqNum(789) | — | — | — | — | ✓ | ✓ |
| ApplVerID / DefaultApplVerID | — | — | — | — | — | ✓ |
| Timestamp sub-second precision | s | s | ms | ms | ms+ | up to ps |

## Application-level rejects

Messages that are valid at the session level but cannot be processed by the application (unsupported MsgType, conditionally required field missing, unknown security) are answered with **BusinessMessageReject(j)** (FIX 4.2+), carrying RefSeqNum(45), RefMsgType(372), BusinessRejectReason(380) and BusinessRejectRefID(379). The application triggers this by returning `Reject::business(reason, text)` from `fromApp`. Unknown MsgTypes get reason 3 (unsupported message type) automatically.

## Edge cases checklist

Each item has a named conformance scenario:

- Logon received while already logged on → Reject or Logout per spec.
- First message on a new connection is not Logon → disconnect without reply (acceptor).
- Logon with a duplicate SessionID while that session is connected elsewhere → reject the second connection.
- Gap during a resend (resend of a resend) → nested gap handling with the correct range.
- SequenceReset-GapFill with NewSeqNo ≤ MsgSeqNum → Reject reason 5.
- PossDup application message with a sequence number already processed → silently ignore.
- Heartbeat with a TestReqID we never sent → accept and log.
- Logout received during a resend → stop resending, reply Logout, disconnect.
- Disconnect in the middle of writing a message → partial frame never journaled twice; resend works after reconnect.
- Clock jumps (NTP step) → timers use the monotonic clock; schedules use wall time, with hysteresis.
