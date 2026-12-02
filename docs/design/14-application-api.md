# Application API

> **Status:** draft v2 (Java rework, design commit 14)\
> **Satisfies:** FR-API-01..05, FR-SES-09..10, G7, NFR-DET-01

## Design goals

1. **Familiar.** A QuickFIX/J developer recognises the seven callbacks, the session ID and the settings on day one.
2. **Zero-GC** in steady state: flyweights in, flyweights out, and the cost of convenience is explicit (`…AsString()`, `copyTo`, `detach`).
3. **Hard to misuse.** View lifetimes are clear, sends return a status, and protocol decisions are return values, not exceptions.
4. **Wire-agnostic.** The same handler code runs over tagvalue/FIX and SBE/FIXP sessions.

## Application callbacks

```java
package io.turingfix.engine;

public interface Application {
    default void onCreate(SessionId id) {}
    default void onLogon(Session session) {}
    default void onLogout(Session session, LogoutReason reason) {}

    /** Outbound admin message (e.g. add credentials to Logon). Return PROCEED or DO_NOT_SEND (non-Logon only). */
    default int toAdmin(OutboundMessage message, Session session) { return Decision.PROCEED; }

    /** Inbound admin message (e.g. validate Logon credentials). Return PROCEED or Decision.rejectLogon(reasonCode). */
    default int fromAdmin(MessageView message, Session session) { return Decision.PROCEED; }

    /** Outbound application message, also called for resends with possDup = true. DO_NOT_SEND → gap fill. */
    default int toApp(OutboundMessage message, Session session, boolean possDup) { return Decision.PROCEED; }

    /** Inbound application message. Return PROCEED, Decision.businessReject(reason, refTag) or Decision.sessionReject(reason, refTag). */
    int fromApp(MessageView message, Session session);
}
```

Decisions are encoded `int`s (`io.turingfix.engine.Decision`), so returning a reject allocates nothing. Optional reject text is set on the session's reusable `RejectText` buffer before returning.

| QuickFIX/J (`quickfix.Application`) | TuringFix | Difference |
|---|---|---|
| `onCreate(SessionID)` | `onCreate(SessionId)` | Same |
| `onLogon(SessionID)` | `onLogon(Session)` | A session handle, so the app can send without a lookup |
| `onLogout(SessionID)` | `onLogout(Session, LogoutReason)` | The reason is provided |
| `toAdmin(Message, SessionID)` | `toAdmin(OutboundMessage, Session) → int` | Mutable outbound flyweight |
| `fromAdmin(...) throws FieldNotFound, IncorrectDataFormat, IncorrectTagValue, RejectLogon` | `fromAdmin(MessageView, Session) → int` | Decision values instead of checked exceptions ([ADR-0008](adr/0008-zero-gc-programming-model.md)) |
| `toApp(...) throws DoNotSend` | `toApp(OutboundMessage, Session, boolean possDup) → int` | `possDup` explicit |
| `fromApp(...) throws FieldNotFound, IncorrectDataFormat, IncorrectTagValue, UnsupportedMessageType` | `fromApp(MessageView, Session) → int` | Field errors are values; `Decision.businessReject(...)` |

Callbacks run on the **shard thread** that owns the session (`TFX.AppDispatch=inline`). With `TFX.AppDispatch=queue`, inbound messages are copied into an SPSC ring to an application thread, where `fromApp` runs. Admin callbacks (`fromAdmin`, `toAdmin`) still run on the shard thread, so Logon decisions never wait on a queue.

## Message views and builders

### Inbound

`MessageView` is the zero-copy flyweight over the received bytes. Generated decoders give typed access (see [Dictionaries and Code Generation](06-dictionary-and-codegen.md#generated-flyweight-example)):

```java
public final class OrderGateway implements Application, Fix44Handler {
    private final Fix44Dispatcher dispatcher = new Fix44Dispatcher();   // owns reusable decoders
    private final Decimal lastPx = new Decimal();                        // reusable holders
    private final Decimal lastQty = new Decimal();

    @Override
    public int fromApp(MessageView message, Session session) {
        return dispatcher.dispatch(message, session, this);              // generated "message cracker"
    }

    @Override
    public int onExecutionReport(ExecutionReportDecoder er, Session session) {
        if (er.execType() == ExecType.TRADE) {
            book.fill(er.clOrdId(), er.lastQty(lastQty), er.lastPx(lastPx));   // CharSequence + Decimal, no copies
        }
        PartiesDecoder parties = er.parties();
        while (parties.next()) { /* group iteration, no allocation */ }
        return Decision.PROCEED;
    }

    @Override
    public int onUnhandled(MessageView message, Session session) {
        return Decision.businessReject(BusinessRejectReason.UNSUPPORTED_MESSAGE_TYPE, 0);
    }
}
```

**Lifetime rule:** views and the `CharSequence`s they return are valid until the callback returns. To keep data, copy it into application-owned structures (`MutableAsciiBuffer`, primitives), or call `message.detach(pool)` to keep the whole message in a pooled holder.

### Outbound

Three ways to build, from the most convenient to the fastest:

```java
// 1. Generated encoder: typed, encodes straight into the session's off-heap send buffer.
long seq = session.send(NewOrderSingleEncoder.class, e -> e      // non-capturing lambda: allocated once
    .clOrdId(nextId)                                             // CharSequence or long-to-ASCII
    .side(Side.BUY).symbol("VOD.L")                              // String literals are constants: no allocation
    .orderQty(1_000, 0)                                          // mantissa, scale
    .ordType(OrdType.LIMIT).price(7_215, 2)                      // 72.15
    .transactTime(session.epochNanos()));
if (seq < 0) handle(Status.describe((int) seq));                 // e.g. BACKPRESSURE, NOT_LOGGED_ON

// 2. Template: constant fields pre-rendered once, only variable slots set per send.
NewOrderSingleTemplate tmpl = session.newTemplate(NewOrderSingleTemplate.class, t -> t
    .account("ACC1").handlInst('1').ordType(OrdType.LIMIT).timeInForce(TimeInForce.DAY));
session.send(tmpl.clOrdId(id).side(side).symbol(sym).orderQty(qty, 0).price(px, 2)
                 .transactTime(session.epochNanos()));

// 3. Generic (dictionary-free) writer for tools and dynamic dialects.
session.sendGeneric('D', w -> w.add(11, id).add(54, '1').add(55, "VOD.L"));
```

To stay garbage-free, the lambdas passed to `send` must be **non-capturing**: they are then single static instances. They receive per-send values through the encoder or session state. Code that captures local variables allocates a lambda per call, which ArchUnit flags in `@HotPath` classes. The alternative is an explicit pre-allocated `EncoderCallback` object with fields.

The session stamps BeginString, CompIDs, MsgSeqNum, SendingTime and the trailer. Applications never set them.

## Sending

| Call site | Path | Cost |
|---|---|---|
| Inside a callback, on the shard thread | Direct encode into the send buffer | Lowest: no hand-off |
| `Session.send` from another thread | Body encoded on the caller's thread into a claimed slot of the shard's off-heap MPSC ring; the shard stamps the header and writes on its next loop iteration | One hand-off (~150–400 ns + loop latency) |
| `Engine.send(SessionId, …)` | Lookup + as above | Same, plus a primitive-map lookup |

Return values: a `long`. On the shard thread a value ≥ 0 is the assigned sequence number. From other threads a value ≥ 0 is a send ticket; the sequence number is reported via `onSent` if subscribed. Negative values are `Status` codes: `NOT_LOGGED_ON` (configurable: queue until logon, or fail), `BACKPRESSURE`, `MESSAGE_TOO_LARGE`, `VALIDATION_FAILED` (when outbound validation is enabled).

## Engine lifecycle

```java
public static void main(String[] args) throws Exception {
    Settings settings = Settings.load(Path.of("sessions.cfg"));
    OrderGateway app = new OrderGateway();
    try (Engine engine = Engine.create(settings, app)) {   // validates, creates sessions, maps journals
        engine.warmUp();                                   // drives every hot path until C2-compiled
        engine.start();                                    // starts shards + service thread; initiators connect
        ShutdownSignal.await();
        engine.stop(StopMode.GRACEFUL_LOGOUT, Duration.ofSeconds(5));
    }
}
```

`Engine` replaces QuickFIX/J's `SocketInitiator`, `SocketAcceptor` and their `Threaded*` variants: roles are per session, and threading is configuration ([ADR-0002](adr/0002-shard-per-core-threading.md)).

## QuickFIX/J migration shim (FR-API-04)

The `turingfix-compat-qfj` module lets an existing QuickFIX/J application run on TuringFix with **source-level** changes limited to its bootstrap code:

- It implements QuickFIX/J's `quickfix.Application` callback contract on top of the TuringFix engine. It creates real QuickFIX/J `quickfix.Message` objects (using `quickfixj-core`'s message classes) from TuringFix views, and translates `Decision`s to and from QuickFIX/J exceptions (`RejectLogon`, `DoNotSend`, `FieldNotFound`, `IncorrectTagValue`, `UnsupportedMessageType`).
- It provides `io.turingfix.compat.qfj.TfxInitiator` / `TfxAcceptor`, which take QuickFIX/J's `SessionSettings`, `Application`, `MessageStoreFactory`-style arguments, plus a `Session.sendToTarget` equivalent.
- `MessageCracker` subclasses work unchanged.
- It is **convenient, not zero-GC**: it allocates exactly as QuickFIX/J does, but still benefits from TuringFix's session layer, journal and transport.

Migration path: switch the bootstrap to `TfxInitiator` (hours), confirm behaviour with the acceptance and interop suites, then move hot handlers to native flyweights one at a time (days), measuring with `tfxbench` and JFR allocation profiles.

Coverage target: the QuickFIX/J `quickfixj-examples` applications (Banzai, Executor, OrderMatch) run on the shim and pass their scenarios. This is an M9 exit criterion.

## Examples (shipped in `examples/`)

| Example | Shows |
|---|---|
| `tradeclient` | Initiator; interactive order entry; encoders |
| `executor` | Acceptor that fills every order; dispatch + templates |
| `ordermatch` | Small matching engine; multiple sessions; market data |
| `dualstack` | The same handler over FIX 4.4 tagvalue and FIXP-SBE, switched by configuration |
| `qfj-port` | A QuickFIX/J application (Banzai-style) running on the shim |
| `latency-probe` | Ping-pong between two engines with histogram output and a GC-count check |
