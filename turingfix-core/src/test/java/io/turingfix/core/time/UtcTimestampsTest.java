package io.turingfix.core.time;

import static org.assertj.core.api.Assertions.assertThat;

import io.turingfix.core.buffer.Bytes;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

class UtcTimestampsTest {

  private static long parse(String s) {
    return UtcTimestamps.parse(Bytes.wrap(s.getBytes(StandardCharsets.US_ASCII)), 0, s.length());
  }

  @ParameterizedTest
  @CsvSource({
    "20261201-22:31:00, 2026-12-01T22:31:00Z",
    "20261201-22:31:00.123, 2026-12-01T22:31:00.123Z",
    "20261201-22:31:00.123456, 2026-12-01T22:31:00.123456Z",
    "20261201-22:31:00.123456789, 2026-12-01T22:31:00.123456789Z",
    "20261201-22:31:00.123456789012, 2026-12-01T22:31:00.123456789Z",
    "20240229-00:00:00, 2024-02-29T00:00:00Z",
    "19700101-00:00:00, 1970-01-01T00:00:00Z",
  })
  void parsesAllPrecisions(String fix, String iso) {
    Instant i = Instant.parse(iso);
    assertThat(parse(fix)).isEqualTo(i.getEpochSecond() * 1_000_000_000L + i.getNano());
  }

  @ParameterizedTest
  @ValueSource(
      strings = {
        "",
        "20261201",
        "20261301-00:00:00",
        "20260230-00:00:00",
        "20230229-00:00:00",
        "20261201-24:00:00",
        "20261201 22:31:00",
        "20261201-22:31:00.12",
        "20261201-22:31:00,123",
        "2026120x-22:31:00",
      })
  void rejectsMalformed(String fix) {
    assertThat(parse(fix)).isEqualTo(UtcTimestamps.INVALID);
  }
}
