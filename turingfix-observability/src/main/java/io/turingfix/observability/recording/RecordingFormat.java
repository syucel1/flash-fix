package io.turingfix.observability.recording;

/**
 * Segment file layout. Files are created at their full size, so a zero record length marks the
 * end of the data written so far - which also makes a half-written file after a crash readable.
 *
 * <pre>
 * file   := header(64) record* zero-fill
 * header := "TFXR" u16 version u16 reserved u32 segment-index u32 reserved
 *           i64 created-epoch-nanos u32 segment-size ... (padded to 64)
 * record := u32 length (bytes after this 8-byte prefix) u16 event-type u16 reserved
 *           event[length], padded to a multiple of 8
 * </pre>
 */
public final class RecordingFormat {

  public static final int MAGIC = 0x5258_4654; // "TFXR" little-endian
  public static final int VERSION = 1;
  public static final int FILE_HEADER = 64;
  public static final int RECORD_HEADER = 8;
  public static final String SUFFIX = ".tfxr";

  static final int H_MAGIC = 0;
  static final int H_VERSION = 4;
  static final int H_SEGMENT = 8;
  static final int H_CREATED = 16;
  static final int H_SIZE = 24;

  private RecordingFormat() {}

  static int align(int n) {
    return (n + 7) & ~7;
  }

  /** "recording-000042.tfxr" */
  public static String fileName(String prefix, long segment) {
    return String.format("%s-%06d%s", prefix, segment, SUFFIX);
  }
}
