# Glossary

> **Status:** draft v2 (Java rework, design commit 11); extended as later documents add terms.

| Term | Meaning |
|---|---|
| **Acceptor** | The side of a FIX session that listens for connections and responds to Logon; usually the sell side or venue. |
| **Admin message** | A session-level message: Logon, Logout, Heartbeat, TestRequest, ResendRequest, Reject, SequenceReset. |
| **Allocation guard** | Test helper that measures a thread's allocated bytes (`ThreadMXBean.getThreadAllocatedBytes`) around a scenario and fails if any were allocated. |
| **Application-to-wire latency** | Time from the application calling `send` to the last byte being handed to the NIC (or kernel). The headline latency metric. |
| **ApplVerID** | Tag 1128. Identifies the application-layer FIX version of a message on a FIXT 1.1 session. DefaultApplVerID (1137) sets the session default. |
| **BeginString** | Tag 8. First field of every tagvalue message; identifies the session protocol version (e.g. `FIX.4.4`, `FIXT.1.1`). |
| **BodyLength / CheckSum** | Tags 9 and 10. Byte count of the message body, and modulo-256 sum of all bytes before tag 10. Used for framing and integrity. |
| **Busy polling** | Spinning on a socket or queue instead of blocking, trading CPU for latency. |
| **C2** | HotSpot's optimising JIT compiler. Hot paths must be C2-compiled (after warm-up) before latency is measured or sessions go live. |
| **Coordinated omission** | A benchmarking error where a slow response delays the next request, hiding queueing delay. Corrected by measuring from the intended send time. |
| **Data dictionary** | Metadata describing fields, messages, components and groups for a FIX version; drives validation and code generation. |
| **Dialect** | A counterparty-specific variant of FIX: custom fields, messages, enums or usage rules. |
| **Epsilon GC** | A no-op garbage collector (`-XX:+UseEpsilonGC`) that never reclaims memory. Used in tests: any steady-state allocation eventually exhausts the heap and fails the run. |
| **FFM API** | Java's Foreign Function & Memory API (`java.lang.foreign`, final in Java 22): off-heap `MemorySegment`s, `Arena`s, mapped files and native downcalls. |
| **FIXP** | FIX Performance Session Layer: a lightweight, encoding-independent session protocol with selectable delivery guarantees per flow. |
| **FIXS** | FIX-over-TLS: the FIX standard for securing sessions with TLS. |
| **FIXT** | FIX Transport 1.1: the session layer separated from application versions (used with FIX 5.0+). |
| **Flow (FIXP)** | One direction of a FIXP session, typed as Recoverable, Idempotent, Unsequenced or None. |
| **Flyweight** | A small reusable object that reads or writes fields in place over a buffer, instead of materialising a new object per message. |
| **Gap fill** | A SequenceReset(4) with GapFillFlag(123)=Y, telling the peer to skip sequence numbers that will not be resent (typically admin messages). |
| **Hot path** | Code executed per message on the latency-critical thread. Subject to the no-alloc, no-lock, no-syscall rules. |
| **Initiator** | The side of a FIX session that connects and sends the first Logon; usually the buy side. |
| **IR** | Internal Representation: TuringFix's normalised in-memory model of a dictionary, produced from QuickFIX XML or Orchestra. |
| **Journal** | TuringFix's append-only memory-mapped log of outbound messages and session events, used for resends and recovery. |
| **Kernel bypass** | Networking that avoids the OS kernel on the data path (e.g. Solarflare Onload, TCPDirect, ef_vi, DPDK). |
| **Orchestra** | FIX Orchestra: the standard for machine-readable rules of engagement (messages, fields, code sets, workflows). |
| **PossDupFlag** | Tag 43. Marks a message as a possible duplicate (resent). Must carry OrigSendingTime(122). |
| **Repeating group** | A counted sequence of field sets, introduced by a NumInGroup field and delimited by its first field. |
| **Safepoint** | A point where the JVM can pause Java threads (for GC, deoptimisation, biased-lock revocation and so on). Time-to-safepoint is a latency source to monitor. |
| **SBE** | Simple Binary Encoding: the FIX binary encoding with fixed field offsets and schema-driven layout. |
| **Sequence number** | MsgSeqNum (34). Per-direction counter used to detect loss and duplication. |
| **Session ID** | The identity of a FIX session: BeginString + SenderCompID + TargetCompID (+ optional sub/location IDs and qualifier). |
| **Shard** | A TuringFix execution unit: one thread that owns a set of sessions and their sockets, run to completion. |
| **SOFH** | Simple Open Framing Header: a 6-byte header giving message length and encoding type. |
| **SOH** | Start-of-header byte (`0x01`): the field delimiter in tagvalue encoding. |
| **Tagvalue** | The classic FIX ASCII encoding `tag=value<SOH>`, standardised as ISO 3531-1. |
| **Template (outbound)** | A pre-serialised message in which only variable fields are patched before sending. |
| **Warm-up** | Driving every hot path with synthetic traffic at start-up so the JIT compiles it and pools reach steady size before real sessions start. |
| **Zero GC** | A steady state in which no objects are allocated, so the garbage collector never runs. TuringFix's goal on every shard thread after warm-up. |
| **Zero-copy view** | A view (flyweight) referring to fields inside the receive buffer instead of copying them. |
