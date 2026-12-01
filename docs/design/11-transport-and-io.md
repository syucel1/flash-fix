# Transport and I/O

> **Status:** draft v1 (design commit 6)\
> **Satisfies:** FR-TRN-01..05, FR-SES-08, NFR-LAT-02, NFR-POR-02

## Transport abstraction

The transport layer (`tfx_transport`) moves bytes between sockets and the per-connection rings. It knows nothing about FIX. Each shard owns one **reactor**, chosen at start-up:

```cpp
namespace tfx::net {
template <class Backend>             // static polymorphism: no virtual calls per event
class Reactor {
public:
    Expected<ConnId> adopt(Socket s, ConnHandler& h) noexcept;      // after connect/accept hand-over
    int  poll(Timestamp now) noexcept;                               // returns work done
    Expected<size_t> write(ConnId c, std::span<const std::byte> bytes) noexcept;
    void close(ConnId c, CloseReason r) noexcept;
};

struct ConnHandler {                  // implemented by the engine's connection object
    virtual RecvBuffer& recv_buffer() noexcept = 0;   // where to read into
    virtual void on_readable(size_t new_bytes, Timestamp now) noexcept = 0;
    virtual void on_writable(Timestamp now) noexcept = 0;
    virtual void on_closed(CloseReason r, Timestamp now) noexcept = 0;
};
}
```

The backend is a template parameter, so each shard's loop is compiled for exactly one backend. The handler is called once per I/O event (not per field), so its virtual call is negligible.

## Linux backends

| Backend | Mechanism | Latency | CPU | When to use |
|---|---|---|---|---|
| `EpollBackend` (**default**) | `epoll_wait` edge-triggered; timeout 0 when busy-polling, otherwise up to the next timer | Good | Low to high, depending on idle strategy | General use |
| `BusyPollBackend` | `epoll_wait(…, 0)` in a spin plus `SO_BUSY_POLL` / `SO_PREFER_BUSY_POLL` on sockets | Better: avoids interrupt and wake-up latency | One core per shard at 100% | Dedicated, isolated cores |
| `IoUringBackend` (opt., `TFX_WITH_IOURING`) | Multishot recv into registered buffers, linked sends, `SQPOLL` optional | Good, with fewer syscalls at high session counts | Medium | Many sessions per shard |
| `TcpDirectBackend` (opt., `TFX_WITH_TCPDIRECT`) | Solarflare/AMD TCPDirect `zf_*` zero-copy API | Best (sub-µs wire) | One core per shard | Co-located HFT |

**Onload** (Solarflare/AMD) accelerates the default epoll backend transparently via `LD_PRELOAD`. TuringFix's benchmark suite has an Onload profile, because that is how most firms deploy (FR-TRN-04).

## Windows backend

`WsaPollBackend` uses `WSAPoll` on non-blocking sockets, plus a busy-poll variant. It is functionally complete and good for development and moderate-latency production, but it is **not** the performance reference (NFR-POR-02). An IOCP / Registered I/O (RIO) backend is a post-1.0 candidate.

## Socket configuration

| Setting | Default | Effect |
|---|---|---|
| `SocketNodelay` (QuickFIX) | Y | `TCP_NODELAY`: disable Nagle |
| `SocketSendBufferSize`, `SocketReceiveBufferSize` (QuickFIX) | OS default | `SO_SNDBUF` / `SO_RCVBUF` |
| `TFX.TcpQuickAck` | Y (Linux) | `TCP_QUICKACK` re-armed after each read |
| `TFX.BusyPollMicros` | 0 | `SO_BUSY_POLL` budget |
| `TFX.IpTos` | unset | DSCP marking |
| `TFX.TcpKeepAlive` | N | OS keep-alive (FIX heartbeats already cover liveness) |
| `SocketConnectHost[<n>]`, `SocketConnectPort[<n>]` (QuickFIX) | — | Failover list for initiators |
| `SocketConnectSourceHost`, `SocketConnectSourcePort` (QuickFIX) | — | Bind the local address (multi-homed hosts) |
| `SocketAcceptHost`, `SocketAcceptPort` (QuickFIX) | — | Acceptor listener |

## Connection management

### Initiators

1. When a session is in schedule and disconnected, the shard asks the **service thread** to resolve and connect. DNS and connect can block or take milliseconds, so they never run on a shard.
2. The service thread performs a non-blocking connect (and the TLS handshake, if configured), then hands the connected socket to the owning shard through a control ring.
3. On failure, the next address in the failover list is tried. After a full cycle, the reconnect timer is armed (`ReconnectInterval`, optional exponential back-off with jitter: `TFX.ReconnectBackoffMax`).

### Acceptors

1. The listener runs on the service thread. On accept, it reads from the new socket until the first complete message (Logon) has arrived, with a `LogonTimeout` and a size cap.
2. It identifies the session from the Logon's CompIDs (or dynamic session templates, FR-SES-11) and checks the source IP allowlist ([Security](12-security.md)).
3. It hands the socket **and the bytes already read** to the owning shard. The shard's session processes the Logon as if it had read it.
4. Unknown sessions are rejected by closing the socket, without a FIX reply, as the specification recommends for unidentified counterparties.

## Write path and back-pressure

- Messages are encoded into the connection's **send ring**, journaled, then written with `send()` (or `writev()` when two non-adjacent segments must be sent, for example after a ring wrap without mirroring).
- **Write coalescing** (`TFX.WriteCoalescing`, default `loop`): messages encoded during one loop iteration for the same connection go out in one `send()`. This saves syscalls under bursts. Setting `immediate` sends each message on its own for the lowest single-message latency.
- **Partial writes** leave the tail in the send ring and arm writability. The session keeps encoding new messages behind it, up to the ring's high watermark.
- **High watermark reached** → `send()` returns `Error::Backpressure` to the application, which may retry or drop. Resends pause until the ring drains below the low watermark.
- **Slow consumer detection.** If the ring stays above the high watermark for longer than `TFX.SlowConsumerTimeoutMs`, the session is flagged (metric and event). By policy it either keeps going or disconnects (`TFX.SlowConsumerPolicy=flag|disconnect`).

## Kernel-bypass considerations

- The mirrored receive and send rings are compatible with Onload. TCPDirect provides its own zero-copy receive buffers. With TCPDirect the framer reads directly from the stack's buffers when a message is contiguous, and copies into the ring only when a message spans buffers.
- Timestamps for latency measurement can use NIC hardware timestamps (`SO_TIMESTAMPING`) where available. This lets benchmarks report true wire-to-wire latency, not just application-to-socket.
