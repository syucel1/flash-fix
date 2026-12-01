# Application API

> **Status:** draft v1 (design commit 7)\
> **Satisfies:** FR-API-01..05, FR-SES-09..10, G7, NFR-DET-01

## Design goals

1. **Familiar.** A QuickFIX developer recognises the seven callbacks, the session ID and the settings on day one.
2. **Zero-copy and zero-allocation** in steady state, with the cost of convenience explicit (`copy`, `detach`).
3. **Hard to misuse.** View lifetimes are clear, sends return `Expected`, and protocol decisions are expressed as return values, not exceptions.
4. **Wire-agnostic.** The same handler code runs over tagvalue/FIX and SBE/FIXP sessions.

## Application callbacks

```cpp
namespace tfx {
class Application {
public:
    virtual ~Application() = default;
    virtual void   on_create (const SessionId&) noexcept {}
    virtual void   on_logon  (Session&) noexcept {}
    virtual void   on_logout (Session&, LogoutReason) noexcept {}
    // Outbound admin (e.g. add credentials to Logon). Return Proceed or DoNotSend (for non-Logon messages).
    virtual Decision to_admin  (OutboundAdmin&, Session&) noexcept { return Decision::Proceed; }
    // Inbound admin (e.g. validate Logon credentials). Return Proceed or RejectLogon{text}.
    virtual Decision from_admin(const InboundMessage&, Session&) noexcept { return Decision::Proceed; }
    // Outbound application message (also called for resends with possdup=true). DoNotSend → gap fill.
    virtual Decision to_app    (OutboundApp&, Session&, PossDup) noexcept { return Decision::Proceed; }
    // Inbound application message. Return Proceed, Reject::business(...), or Reject::session(...).
    virtual Decision from_app  (const InboundMessage&, Session&) noexcept = 0;
};
}
```

| QuickFIX | TuringFix | Difference |
|---|---|---|
| `onCreate(SessionID)` | `on_create(SessionId)` | Same |
| `onLogon(SessionID)` | `on_logon(Session&)` | A session handle, so the app can send without a lookup |
| `onLogout(SessionID)` | `on_logout(Session&, LogoutReason)` | The reason is provided |
| `toAdmin(Message&, SessionID)` | `to_admin(OutboundAdmin&, Session&)` | Mutable outbound view |
| `fromAdmin(...) throw(RejectLogon, …)` | `from_admin(...) → Decision` | Decision values instead of exceptions (ADR-0004) |
| `toApp(...) throw(DoNotSend)` | `to_app(..., PossDup) → Decision` | `PossDup` explicit |
| `fromApp(...) throw(FieldNotFound, IncorrectTagValue, UnsupportedMessageType)` | `from_app(...) → Decision` | Field errors are values; `Reject::business(BusinessRejectReason, text)` |

Callbacks run on the **shard thread** that owns the session (`TFX.AppDispatch=inline`). With `TFX.AppDispatch=queue`, inbound messages are copied into an SPSC ring to an application thread, where the same callbacks run. In that mode `Decision` values for admin callbacks still execute on the shard thread, through a small synchronous admin hook, so Logon decisions never wait on a queue.

## Message views and builders

### Inbound

`InboundMessage` is a wire-agnostic view (tagvalue `MessageView` or SBE decoder underneath):

```cpp
Decision from_app(const tfx::InboundMessage& msg, tfx::Session& s) noexcept override {
    return fix44::dispatch(msg, *this);            // generated cracker → typed on(...) overloads
}

Decision on(const fix44::ExecutionReport& er, tfx::Session& s) noexcept {
    if (er.exec_type() == fix44::ExecType::Trade) {
        book_.fill(er.cl_ord_id(), er.last_qty(), er.last_px());   // string_view + Decimal, no copies
    }
    for (auto party : er.parties()) { /* group iteration, no allocation */ }
    return Decision::Proceed;
}

Decision on_unhandled(const tfx::InboundMessage& msg, tfx::Session&) noexcept {
    return tfx::Reject::business(tfx::BusinessRejectReason::UnsupportedMessageType);
}
```

**Lifetime rule:** views are valid until the callback returns. To keep a message, call `msg.copy_to(buffer)` (caller-owned) or `msg.detach(pool)` (pool-owned handle, returned to the pool on destruction).

### Outbound

Three ways to build, from the most convenient to the fastest:

```cpp
// 1. Generated builder: typed, encodes straight into the session's send buffer.
auto r = s.send([&](fix44::NewOrderSingleBuilder& b) {
    b.cl_ord_id(next_id()).side(fix44::Side::Buy).symbol("VOD.L")
     .order_qty(Decimal{1000}).ord_type(fix44::OrdType::Limit).price(Decimal{"72.15"})
     .transact_time(s.now());
});
if (!r) handle(r.error());                        // e.g. Error::Backpressure, Error::NotLoggedOn

// 2. Template: constant fields pre-rendered once, only variable slots set per send.
auto tmpl = s.make_template<fix44::NewOrderSingleTemplate>([](auto& t) {
    t.account("ACC1").handl_inst('1').ord_type(fix44::OrdType::Limit).time_in_force(fix44::TimeInForce::Day);
});
s.send(tmpl.cl_ord_id(id).side(side).symbol(sym).order_qty(q).price(px).transact_time(s.now()));

// 3. Generic (dictionary-free) writer for tools and dynamic dialects.
s.send_generic("D", [&](tv::FieldWriter& w) { w.add(11, id).add(54, '1').add(55, "VOD.L"); });
```

The session stamps BeginString, CompIDs, MsgSeqNum, SendingTime and the trailer. Applications never set them.

## Sending

| Call site | Path | Cost |
|---|---|---|
| Inside a callback, on the shard thread | Direct encode into the send ring | Lowest: no hand-off |
| `Session::send` from another thread | Body encoded on the caller's thread into the shard's MPSC ring; the shard stamps the header and writes on its next loop iteration | One hand-off (~100–300 ns + loop latency) |
| `Engine::send(SessionId, …)` | Lookup + as above | Same, plus a hash lookup |

Return values: `Expected<SeqNum>` on the shard thread (the assigned sequence number), and `Expected<SendTicket>` from other threads (the sequence number is reported via `on_sent` if subscribed). Errors: `NotLoggedOn` (configurable: queue until logon, or fail), `Backpressure`, `MessageTooLarge`, `ValidationFailed` (when outbound validation is enabled).

## Engine lifecycle

```cpp
int main() {
    auto settings = tfx::load_settings("sessions.cfg").value();
    MyApp app;
    tfx::Engine engine{settings, app};             // validates, creates sessions, maps journals
    engine.start();                                // starts shards + service thread; initiators connect
    wait_for_signal();
    engine.stop(tfx::StopMode::GracefulLogout, 5s);
}
```

`Engine` replaces QuickFIX's `SocketInitiator`/`SocketAcceptor`/`Threaded*`: roles are per session, and threading is configuration ([ADR-0002](adr/0002-shard-per-core-threading.md)). `tfx::Initiator` and `tfx::Acceptor` aliases exist for readability and for the compat shim.

## QuickFIX migration shim (FR-API-04)

`#include <turingfix/compat/quickfix.hpp>` provides source-level look-alikes for the most-used QuickFIX types: `FIX::Application`, `FIX::SessionID`, `FIX::Message`, `FIX::Session::sendToTarget`, `FIX::SocketInitiator`, `FIX::SessionSettings`, `FIX::FileStoreFactory`, `FIX::MessageCracker` and the field classes (`FIX::ClOrdID`, …).

- The shim translates `Decision`s to and from QuickFIX exceptions and builds owning `FIX::Message` objects. It is **convenient, not fast**: it allocates like QuickFIX does.
- Migration path: compile the existing app against the shim (hours), then move hot handlers to native views one at a time (days), measuring with `tfxbench`.
- Coverage target: the QuickFIX `examples/` applications (tradeclient, executor, ordermatch) compile and pass their scenarios with minimal changes. This is an M9 exit criterion.

## Examples (shipped in `examples/`)

| Example | Shows |
|---|---|
| `tradeclient` | Initiator; interactive order entry; builders |
| `executor` | Acceptor that fills every order; dispatch + templates |
| `ordermatch` | Small matching engine; multiple sessions; market data |
| `dualstack` | The same handler over FIX 4.4 tagvalue and FIXP-SBE, switched by configuration |
| `quickfix_port` | An unmodified QuickFIX app compiled against the shim |
| `latency_probe` | Ping-pong between two engines with HdrHistogram output |
