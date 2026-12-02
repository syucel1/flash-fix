# Transport and I/O

> **Status:** draft v2 (Java rework, design commit 14)\
> **Satisfies:** FR-TRN-01..05, FR-SES-08, NFR-LAT-02, NFR-POR-02, NFR-DET-01

## Transport abstraction

The transport layer (`turingfix-transport`) moves bytes between `SocketChannel`s and the per-connection off-heap buffers. It knows nothing about FIX. Each shard owns one **poller**, chosen at start-up:

```java
// io.turingfix.transport
public interface Poller {                       // one per shard; each implementation is a final class
    int  adopt(SocketChannel ch, SSLEngine tlsOrNull, ConnectionHandler h);   // after connect/accept hand-over
    int  poll(long nowNanos);                   // returns work done
    long write(int connId, Bytes src, int offset, int length);                 // bytes written, or Status < 0
    void close(int connId, int reason);
}

public interface ConnectionHandler {            // implemented by the engine's connection object
    Bytes recvBuffer();                         // where to read into (off-heap)
    void onReadable(int newBytes, long nowNanos);
    void onWritable(long nowNanos);
    void onClosed(int reason, long nowNanos);
}
```

Each shard uses exactly one poller implementation, so these call sites are monomorphic and inlined by C2.

## Poller implementations

| Poller | Mechanism | Latency | CPU | When to use |
|---|---|---|---|---|
| `SelectorPoller` (**default**) | NIO `Selector` in non-blocking mode, using `selectNow(Consumer<SelectionKey>)` with a pre-allocated consumer, so no selected-key set is iterated | Good | Low to high, depending on idle strategy | General use; many sessions per shard |
| `BusyPollPoller` | No selector: loops over the shard's channels calling non-blocking `read()` directly | Better: avoids selector overhead and wake-ups | One core per shard at 100% | Few sessions per shard on isolated cores |
| `BlockingPoller` | `select(timeout)` to the next timer | Worst | Lowest | Development, many idle sessions |
| Native pollers (post-1.0) | io_uring or TCPDirect via FFM downcalls (Java 22+) | Best | One core per shard | Co-located HFT ([FR-TRN-05](02-requirements.md)) |

**Why the selector needs care:** iterating `Selector.selectedKeys()` with the classic `Iterator` allocates on every `select`. Since JDK 11, `Selector.select(Consumer<SelectionKey>)` and `selectNow(Consumer)` deliver ready keys to a callback without building or iterating the set. TuringFix uses those overloads with a **pre-allocated, non-capturing** consumer, and attaches each connection object to its `SelectionKey` once, at registration. The zero-allocation claim is verified by `AllocationGuard` tests and Epsilon-GC runs on every supported JDK, not assumed.

**Onload** (Solarflare/AMD) accelerates the JVM transparently (`onload java …`), because the JDK uses the standard socket syscalls that Onload intercepts. TuringFix's benchmark suite has an Onload profile, because that is how most firms deploy kernel bypass with Java (FR-TRN-04).

## Platforms

The NIO pollers run unchanged on Linux (epoll underneath), Windows (WSAPoll/IOCP-based selector in the JDK) and macOS (kqueue). Linux x86-64 is the performance reference (NFR-POR-02).

## Socket configuration

| Setting | Default | Effect |
|---|---|---|
| `SocketTcpNoDelay` (QuickFIX/J) | Y | `StandardSocketOptions.TCP_NODELAY` |
| `SocketSendBufferSize`, `SocketReceiveBufferSize` (QuickFIX/J) | OS default | `SO_SNDBUF` / `SO_RCVBUF` |
| `SocketKeepAlive` (QuickFIX/J) | N | `SO_KEEPALIVE` (FIX heartbeats already cover liveness) |
| `SocketTrafficClass` (QuickFIX/J) | unset | `IP_TOS` / DSCP marking |
| `TFX.TcpQuickAck` | Y (Linux) | `jdk.net.ExtendedSocketOptions.TCP_QUICKACK` where available |
| `SocketConnectHost[<n>]`, `SocketConnectPort[<n>]` (QuickFIX/J) | — | Failover list for initiators |
| `SocketLocalHost`, `SocketLocalPort` (QuickFIX/J) | — | Bind the local address (multi-homed hosts) |
| `SocketAcceptAddress`, `SocketAcceptPort` (QuickFIX/J) | — | Acceptor listener |

## Connection management

### Initiators

1. When a session is in schedule and disconnected, the shard asks the **service thread** to resolve and connect. DNS resolution (`InetAddress`, which allocates) and connect can take milliseconds, so they never run on a shard.
2. The service thread performs a non-blocking `SocketChannel.connect`, completes it with `finishConnect`, and runs the TLS handshake if configured. It then hands the connected channel (and `SSLEngine`) to the owning shard through a control ring.
3. On failure, the next address in the failover list is tried. After a full cycle, the reconnect timer is armed (`ReconnectInterval`, optional exponential back-off with jitter: `TFX.ReconnectBackoffMax`).

### Acceptors

1. The listener (`ServerSocketChannel`) runs on the service thread. On accept, it reads from the new channel until the first complete message (Logon) has arrived, with a `LogonTimeout` and a size cap.
2. It identifies the session from the Logon's CompIDs (or dynamic session templates, FR-SES-11) and checks the source IP allowlist ([Security](12-security.md)).
3. It hands the channel **and the bytes already read** to the owning shard. The shard's session processes the Logon as if it had read it.
4. Unknown sessions are rejected by closing the channel, without a FIX reply, as the specification recommends for unidentified counterparties.

Connection set-up allocates (`SocketChannel`, `SelectionKey`, `InetSocketAddress`, `SSLEngine`). This is acceptable because it happens on the service thread, once per connection. The shard's steady state is unaffected. [Connections: Initiator and Acceptor](19-connections-initiator-acceptor.md) shows the full component and sequence diagrams.

## Write path and back-pressure

- Messages are encoded into the connection's off-heap **send buffer**, journaled, then written with `channel.write(buffer)` from the message start. A direct buffer avoids the JDK's temporary native copy.
- **Write coalescing** (`TFX.WriteCoalescing`, default `loop`): messages encoded during one loop iteration for the same connection go out in one `write()`. This saves syscalls under bursts. `immediate` writes each message on its own for the lowest single-message latency.
- **Partial writes** leave the tail in the send buffer, and `OP_WRITE` is set on the key (or the busy poller retries). The session keeps encoding new messages behind the tail, up to the high watermark.
- **High watermark reached** → `send()` returns `Status.BACKPRESSURE` to the application, which may retry or drop. Resends pause until the buffer drains below the low watermark.
- **Slow consumer detection.** If the buffer stays above the high watermark for longer than `TFX.SlowConsumerTimeoutMs`, the session is flagged (metric and event). By policy it either keeps going or disconnects (`TFX.SlowConsumerPolicy=flag|disconnect`).

## Latency measurement hooks

Timestamps for latency measurement use `System.nanoTime()` at three points: after `read()` returns, before `write()` is called, and after it returns. NIC hardware timestamps are not available through NIO; wire-to-wire validation in the lab uses a packet-capture appliance or the Onload `onload_stackdump` tooling instead.
