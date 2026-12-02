package io.turingfix.observability.codec;

import static org.assertj.core.api.Assertions.assertThat;

import io.turingfix.core.buffer.Bytes;
import io.turingfix.core.time.ManualClock;
import io.turingfix.core.time.SystemNanoClock;
import io.turingfix.dictionary.BundledDictionaries;
import io.turingfix.dictionary.Version;
import io.turingfix.dictionary.runtime.CompiledDictionary;
import io.turingfix.dictionary.runtime.MessageStructure;
import io.turingfix.dictionary.runtime.SessionRejectReason;
import io.turingfix.dictionary.runtime.ValidationResult;
import io.turingfix.dictionary.runtime.ValidationSettings;
import io.turingfix.dictionary.runtime.Validator;
import io.turingfix.observability.metrics.Labels;
import io.turingfix.observability.metrics.MetricRegistry;
import io.turingfix.tagvalue.DataFieldTags;
import io.turingfix.tagvalue.FieldIndex;
import io.turingfix.tagvalue.FixMessages;
import io.turingfix.tagvalue.Framer;
import io.turingfix.tagvalue.SwarTokenizer;
import io.turingfix.testkit.AllocationGuard;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Test;

class MeteredInboundTest {

  private static final CompiledDictionary FIX44 = CompiledDictionary.compile(BundledDictionaries.load(Version.FIX44));
  private static final String ORDER =
      "35=D|49=C|56=B|34=%d|52=20261201-10:00:00.000|11=O1|21=1|55=VOD.L|54=%s|60=20261201-10:00:00.000|38=100|40=2|44=10.5";

  private final MetricRegistry registry = new MetricRegistry("turingfix_", Labels.NONE);
  private final CodecMetrics metrics = new CodecMetrics(registry, "CLIENT->BROKER");
  private final ManualClock clock = new ManualClock(0);

  private MeteredInbound inbound(io.turingfix.core.time.NanoClock c) {
    return new MeteredInbound(
        new Framer(8192, true),
        new SwarTokenizer(DataFieldTags.defaults()),
        new Validator(FIX44, ValidationSettings.DEFAULTS),
        metrics,
        c,
        256,
        10_000);
  }

  private static String order(int seq, String side) {
    return FixMessages.build("FIX.4.4", String.format(ORDER, seq, side));
  }

  /** Records what the listener saw, as text. */
  private static final class Recorder implements InboundListener {
    final List<String> events = new ArrayList<>();

    @Override
    public void onMessage(Bytes b, int offset, int length, FieldIndex fields, MessageStructure s) {
      events.add("message " + s.layout().msgType());
    }

    @Override
    public void onInvalid(Bytes b, int offset, int length, FieldIndex fields, MessageStructure s, ValidationResult r) {
      events.add("invalid " + r.reason() + "/" + r.refTag());
    }

    @Override
    public void onDropped(Bytes b, int offset, int length, int status) {
      events.add("dropped " + length);
    }
  }

  @Test
  void countsEverythingInAMixedStream() {
    String partial = order(5, "1").substring(0, 30);
    // line noise ends at an SOH; the framer re-syncs on "<SOH>8="
    String stream = "junk!\u0001" + order(1, "1") + order(2, "2") + order(3, "Q") + FixMessages.build("FIX.4.4", "35=ZZ|49=C|56=B|34=4|52=20261201-10:00:00") + partial;
    Bytes b = FixMessages.bytes(stream);
    Recorder r = new Recorder();

    int consumed = inbound(clock).process(b, 0, stream.length(), r);

    assertThat(consumed).isEqualTo(stream.length() - partial.length());
    assertThat(r.events)
        .containsExactly("dropped 6", "message D", "message D", "invalid 5/54", "invalid " + SessionRejectReason.INVALID_MSGTYPE + "/35");
    assertThat(metrics.received()).isEqualTo(4);
    assertThat(metrics.garbled()).isEqualTo(1);
    assertThat(metrics.rejects(SessionRejectReason.VALUE_IS_INCORRECT)).isEqualTo(1);
    assertThat(metrics.rejects(SessionRejectReason.INVALID_MSGTYPE)).isEqualTo(1);
    assertThat(metrics.latency("D").count()).isEqualTo(3);
    assertThat(metrics.latency("ZZ").count()).isEqualTo(1); // "other"
  }

  @Test
  void latencyComesFromTheClock() {
    long[] t = {0};
    io.turingfix.core.time.NanoClock stepping = () -> t[0] += 1_500;
    String msg = order(1, "1");
    inbound(stepping).process(FixMessages.bytes(msg), 0, msg.length(), new Recorder());
    assertThat(metrics.latency("D").snapshot().max()).isEqualTo(1_500);
    clock.advance(1, TimeUnit.SECONDS);
  }

  @Test
  void outboundCounting() {
    metrics.onSent(120);
    metrics.onSent(80);
    assertThat(metrics.sent()).isEqualTo(2);
    assertThat(io.turingfix.observability.prometheus.PrometheusTextFormat.write(registry))
        .contains("turingfix_fix_bytes_total{session=\"CLIENT->BROKER\",direction=\"out\"} 200");
  }

  @Test
  void steadyStateDoesNotAllocate() {
    String msg = order(9, "1") + order(10, "2");
    Bytes b = FixMessages.direct(msg, 2048);
    MeteredInbound in = inbound(SystemNanoClock.INSTANCE);
    InboundListener quiet = (buf, off, len, f, s) -> {};
    // the full pipeline needs a longer warm-up before the JIT settles
    AllocationGuard.assertNoAllocation(() -> in.process(b, 0, msg.length(), quiet), 200_000, 100_000);
  }
}
