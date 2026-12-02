package io.turingfix.observability.logging;

import io.turingfix.core.HotPath;
import io.turingfix.core.buffer.Bytes;
import io.turingfix.core.time.EpochClock;

/**
 * The message log a session writes to: encodes each message as an ECS line and queues it on an
 * {@link AsyncLogAppender}. One instance per thread that logs (the encoder isn't shareable);
 * appenders can be shared.
 *
 * <pre>{@code
 * FixMessageLog log = new FixMessageLog(encoder, appender, clock);
 * log.inbound("FIX.4.4:CLIENT->BROKER", buf, offset, length);
 * }</pre>
 */
@HotPath
public final class FixMessageLog {

  private final EcsMessageEncoder encoder;
  private final AsyncLogAppender appender;
  private final EpochClock clock;

  public FixMessageLog(EcsMessageEncoder encoder, AsyncLogAppender appender, EpochClock clock) {
    this.encoder = encoder;
    this.appender = appender;
    this.clock = clock;
  }

  public boolean inbound(CharSequence session, Bytes buf, int offset, int length) {
    return log(true, session, buf, offset, length);
  }

  public boolean outbound(CharSequence session, Bytes buf, int offset, int length) {
    return log(false, session, buf, offset, length);
  }

  private boolean log(boolean inbound, CharSequence session, Bytes buf, int offset, int length) {
    encoder.encode(clock.epochNanos(), inbound, session, buf, offset, length);
    return appender.append(encoder.buffer(), 0, encoder.length());
  }
}
