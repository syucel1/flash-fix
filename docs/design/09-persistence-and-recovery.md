# Persistence and Recovery

> **Status:** draft v2 (Java rework, design commit 13)\
> **Satisfies:** FR-STO-01..06, NFR-REL-01, NFR-DET-01..02

## Requirements recap

- Outbound messages must be retrievable by sequence number for resends, across process restarts (FR-STO-01).
- Sequence numbers in both directions must survive a crash (NFR-REL-01).
- Persisting must not add a syscall or a lock to the send path in the default mode (NFR-DET-02).
- Recovery time must be proportional to recent activity, not total history (FR-STO-04).

## Store interface

The interface mirrors QuickFIX/J's `quickfix.MessageStore` so the semantics are familiar, but it works on off-heap bytes and status codes instead of `String`s and exceptions:

```java
// io.turingfix.store
public interface MessageStore {
    // Outbound messages
    int  append(long seq, Bytes src, int offset, int length, long sentNanos);   // Status
    int  forRange(long beginSeq, long endSeq, StoredMessageVisitor visitor);    // visitor gets (seq, bytes, offset, length)
    // Sequence numbers
    long nextSenderSeq();
    long nextTargetSeq();
    void setNextSenderSeq(long seq);
    void setNextTargetSeq(long seq);
    // Lifecycle
    long creationTimeNanos();
    int  reset(long nowNanos);          // new session period
    int  refresh();                     // RefreshOnLogon
    int  sync();                        // durability point
}
```

Sessions hold the store through its concrete `final` class wherever possible (the default `JournalStore`). The call site is then monomorphic, and C2 inlines it.

## Journal format (default store)

Each session has a directory: `<FileStorePath>/<SessionID>/`.

```
state.tfxs           4 KiB state page (mapped), updated in place
journal-000001.tfxj  segment files, fixed size (default 64 MiB), mapped append-only
journal-000002.tfxj
index.tfxi           dense seq → (segment, offset) array, mapped
archive/2026-12-01/  previous session periods (after reset)
```

### State page

```
offset  size  field
0       8     magic "TFXSTATE" + format version
8       8     creation_time (ns since epoch)
16      8     next_sender_seq   (8-byte aligned, written with a single store)
24      8     next_target_seq   (8-byte aligned, written with a single store)
32      8     last_checkpoint (segment, offset)
40      4     crc32c of bytes 0..39 (refreshed on every checkpoint)
...           reserved
```

Sequence numbers are updated in place with aligned 8-byte `setRelease` stores through a `VarHandle` (or `ValueLayout.JAVA_LONG` on a `MemorySegment`), which are atomic on supported platforms. After a process crash, the page cache still holds the last written values, so no `force()` is needed for **process-crash durability**.

### Journal records

```
+----------+--------+-------+-----------+-------------+---------+--------------+---------+
| len u32  | type   | flags | seq u64   | time_ns u64 | crc32c  | payload …    | pad→8B  |
|          | u16    | u16   |           |             | u32     | (len bytes)  |         |
+----------+--------+-------+-----------+-------------+---------+--------------+---------+
```

| Record type | Payload |
|---|---|
| `OUT_MSG` | Exact outbound bytes as written to the wire (tagvalue or SBE+SOFH) |
| `OUT_ADMIN` | Marker only (no payload). Admin messages are never resent, only gap-filled |
| `SEQ_RESET` | New sender/target sequence numbers (admin command, ResetSeqNumFlag) |
| `CHECKPOINT` | Copy of the state-page fields; lets recovery start here |
| `EVENT` | Logon, logout, disconnect, schedule transitions (for audit and replay) |

- CRC32C uses `java.util.zip.CRC32C`, a JIT intrinsic backed by the CPU's CRC instructions (SSE4.2 on x86, CRC32 on ARMv8). `update(ByteBuffer)` on a direct buffer is allocation-free. It detects torn writes at the tail after a power loss.
- The **index** is a dense array indexed by `seq - base_seq` (outbound sequence numbers are contiguous), so locating a message for resend is a single load.
- Append cost on the hot path: one bulk copy of the message into the mapped segment, plus header fields and the CRC. **No syscall.** Segment roll-over (extending the next file and mapping it with `FileChannel.map`, or `FileChannel.map(…, Arena)` on Java 22+) is done **ahead of time** by the service thread, so the shard always has a pre-mapped next segment.

### Durability modes (FR-STO-03)

| `TFX.PersistMode` | Hot-path cost | Survives process crash | Survives OS crash / power loss |
|---|---|---|---|
| `none` (MemoryStore) | ~0 | ✗ | ✗ |
| `async` (**default**) | buffer copy + CRC (~40–80 ns for 200 B) | ✓ | Up to the last `force()`: the service thread calls `MappedByteBuffer.force()` / `MemorySegment.force()` every `TFX.SyncIntervalMs` (default 10 ms) |
| `sync` | + `force()` per message (tens of µs on NVMe) | ✓ | ✓ before the message is sent |
| `group` | as `sync`, but one flush per loop iteration covers a batch | ✓ | ✓ before the batch is sent |

`PersistMessages=N` (QuickFIX/J key) disables message storage but keeps sequence numbers. All resends then become gap fills.

## Recovery

```mermaid
flowchart TD
    A["Open session directory"] --> B{"state.tfxs valid?<br/>magic, version, CRC"}
    B -- no --> R["Rebuild from journal:<br/>scan all segments"]
    B -- yes --> C["Seek to last checkpoint"]
    C --> D["Scan records forward,<br/>verify CRC per record"]
    D --> E{"Torn / zero record?"}
    E -- yes --> F["Truncate logical tail here"]
    E -- no --> D
    F --> G["Rebuild index entries after checkpoint"]
    R --> G
    G --> H["next_sender_seq = max(state, last OUT seq + 1)<br/>next_target_seq = state value"]
    H --> I["Write CHECKPOINT; session ready"]
```

- Checkpoints are written by the shard every `TFX.CheckpointInterval` messages (default 10,000) and at every logout. Recovery cost is bounded by the interval: at most 10,000 records to scan, typically < 5 ms.
- If the journal shows an outbound message with a sequence number beyond the state page's `next_sender_seq` (the crash happened between append and state update), the journal wins. Messages that may have reached the wire are never re-used for a different message.
- **Inbound recovery is protocol-driven.** If `next_target_seq` lagged behind what was actually processed, the duplicates arrive as PossDup resends and are ignored, or arrive in sequence and are delivered again. Applications that must be exactly-once on inbound handle idempotency by business ID (ClOrdID, ExecID), as the FIX specification recommends. `TFX.PersistInboundSeq=sync` narrows the window if required.

## Store implementations

| Store | Use | Notes |
|---|---|---|
| `NullStore` | Market data / unsequenced flows, tests | Sequence numbers in memory only |
| `MemoryStore` | Tests, non-critical sessions | Ring of slabs, bounded |
| `JournalStore` | **Default** for production | As described above |
| `ExternalStore` adapter | Database or remote replication | The shard appends to an SPSC ring; an adapter thread writes to the external system. Durability is reported asynchronously. A reference adapter (SQLite) post-1.0 demonstrates the interface (FR-STO-06) |

## Archiving and tooling

- On a new session period (schedule reset or `ResetOnLogon`), the current journal set moves to `archive/<date>/` and a fresh set is created. `TFX.ArchiveRetentionDays` controls clean-up, which the service thread performs.
- `tfxlog journal <dir>` decodes a journal into QuickFIX/J-style text logs (`YYYYMMDD-HH:MM:SS.uuuuuu : 8=FIX.4.4|9=…`), JSON, or a pretty field-name view (FR-STO-05).
- `tfxlog verify <dir>` checks CRCs, index consistency and sequence continuity. It is used by the soak tests and by operators after incidents.

## Java-specific notes

- A single mapping is limited to 2 GiB on Java 21 (`MappedByteBuffer`), which is why segments are fixed-size files (default 64 MiB). On Java 22+ the FFM API removes the limit, but segments are kept for rotation and archiving.
- Mappings are released deterministically when a segment is retired: on Java 22+ by closing its `Arena`; on Java 21 the old segment is kept mapped until the session period ends, because `MappedByteBuffer` cannot be unmapped without internal APIs. Bounded by `TFX.JournalSegmentsMappedMax`.
- Journal files are opened with `StandardOpenOption.SPARSE` disabled and pre-touched by the service thread, so first writes from the shard never take a page fault.
