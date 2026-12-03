package io.turingfix.session;

import io.turingfix.core.HotPath;
import io.turingfix.core.buffer.Bytes;
import io.turingfix.core.time.TimestampPrecision;
import io.turingfix.core.time.UtcTimestamps;
import io.turingfix.dictionary.runtime.SessionRejectReason;
import io.turingfix.tagvalue.DataFieldTags;
import io.turingfix.tagvalue.FieldIndex;
import io.turingfix.tagvalue.MessageView;
import io.turingfix.tagvalue.MessageWriter;
import io.turingfix.tagvalue.ResendStamper;
import io.turingfix.tagvalue.SimpleTokenizer;

/**
 * One FIX session, as pure logic. The engine feeds it what happens - a connection, a message, the
 * passage of time - and it answers through its {@link SessionHandler}: bytes to send,
 * disconnects, and notifications.
 *
 * <pre>
 *   connected(now)                 initiator sends Logon, acceptor waits for one
 *   onMessage(now, bytes, fields)  a framed, tokenized (and normally validated) message
 *   onInvalid(now, ...)            one that failed validation: answered with Reject(3)
 *   onTimer(now)                   heartbeats, TestRequests and timeouts; call it often
 *   disconnected(now)              the transport went away
 * </pre>
 *
 * Everything happens on the caller's thread, and time only moves when the caller says so, which
 * makes the session deterministic and easy to test. Times are epoch nanoseconds.
 *
 * <p>Message flow follows the FIX session layer spec (FIX 4.2 to FIXT 1.1): Logon first, sequence
 * gaps answered with a ResendRequest, too-low sequence numbers end the session unless the message
 * is a PossDup, resends replay application messages with PossDupFlag=Y and replace session
 * messages with SequenceReset-GapFill.
 */
@HotPath
public final class Session {

  private static final long SECOND = 1_000_000_000L;

  private final SessionSettings settings;
  private final SessionId id;
  private final MessageStore store;
  private final SessionHandler handler;

  private final Bytes out = Bytes.allocateDirect(64 * 1024);
  private final Bytes resendOut = Bytes.allocateDirect(64 * 1024);
  private final MessageWriter writer = new MessageWriter();
  private final MessageView view = new MessageView(512);
  private final ResendStamper stamper = new ResendStamper(TimestampPrecision.MILLIS);
  private final SimpleTokenizer tokenizer = new SimpleTokenizer(DataFieldTags.defaults());
  private final FieldIndex storedFields = new FieldIndex(512);
  private final MessageView storedView = new MessageView(512);
  private final boolean fix40or41;

  private SessionState state = SessionState.DISCONNECTED;
  private long heartBtIntNanos;
  private long connectedAt;
  private long lastSent;
  private long lastReceived;
  private long logoutSentAt;
  private long testRequestSentAt;
  private int testRequestCounter;
  private String pendingTestRequest;
  private int resendTarget; // highest seq we asked to have resent, 0 when not waiting
  private int resendChunkEnd; // end of the chunk asked for, 0 when the request was open-ended
  private boolean messageOpen;

  // messages that arrived ahead of a gap, replayed once it closes
  private final HoldQueue held = new HoldQueue(1 << 20, 4096);
  private final Bytes heldMessage = Bytes.allocateDirect(64 * 1024);
  private final FieldIndex heldFields = new FieldIndex(512);
  private boolean draining;

  // NextExpectedMsgSeqNum(789): our Logon's MsgSeqNum, and their Logon's when it arrived ahead of a gap
  private int logonSeqSent;
  private int logonSeqPending;

  // resend replay state (one request at a time, on this thread)
  private long replayNow;
  private int replayCursor;
  private int replayGapStart;

  public Session(SessionSettings settings, MessageStore store, SessionHandler handler) {
    this.settings = settings;
    this.id = settings.id();
    this.store = store;
    this.handler = handler;
    this.heartBtIntNanos = settings.heartBtIntSeconds() * SECOND;
    String begin = id.beginString();
    this.fix40or41 = begin.equals("FIX.4.0") || begin.equals("FIX.4.1");
  }

  // --- transport events ---------------------------------------------------------------------

  /** The connection is up. An initiator sends its Logon now. */
  public void connected(long now) {
    connectedAt = now;
    lastReceived = now;
    lastSent = now;
    pendingTestRequest = null;
    resendTarget = 0;
    resendChunkEnd = 0;
    logonSeqPending = 0;
    held.clear();
    if (settings.initiator()) {
      boolean reset = settings.resetOnLogon();
      if (reset) {
        store.reset();
      }
      heartBtIntNanos = settings.heartBtIntSeconds() * SECOND;
      header("A", now).putLong(98, 0).putLong(108, settings.heartBtIntSeconds());
      if (reset) {
        writer.putBoolean(141, true);
      }
      if (settings.enableNextExpectedMsgSeqNum()) {
        writer.putLong(789, store.nextTargetSeqNum());
      }
      logonSeqSent = sendStored(now);
      setState(SessionState.LOGON_SENT);
    } else {
      setState(SessionState.AWAITING_LOGON);
    }
  }

  /** The connection is gone (either side closed it). */
  public void disconnected(long now) {
    if (state == SessionState.DISCONNECTED) {
      return;
    }
    if (settings.resetOnDisconnect()) {
      store.reset();
    }
    setState(SessionState.DISCONNECTED);
  }

  // --- inbound ------------------------------------------------------------------------------

  /** A message that passed framing, tokenizing and validation. */
  public void onMessage(long now, Bytes buf, int offset, int length, FieldIndex fields) {
    process(now, buf, offset, length, fields);
    if (!draining && state.isLoggedOn()) {
      continueResend(now);
      drainHeld(now);
    }
  }

  private void process(long now, Bytes buf, int offset, int length, FieldIndex fields) {
    lastReceived = now;
    view.wrap(buf, offset, length, fields);
    boolean logon = view.isMsgType("A");

    if (state == SessionState.DISCONNECTED) {
      return; // nothing to do with a message on a dead session
    }
    if ((state == SessionState.AWAITING_LOGON || state == SessionState.LOGON_SENT) && !logon) {
      if (state == SessionState.LOGON_SENT && view.isMsgType("5")) {
        onLogout(now); // they refused our Logon; the reason is in Text(58)
        return;
      }
      fatal(now, "first message is not a Logon");
      return;
    }
    if (settings.checkCompId() && !compIdsMatch()) {
      reject(now, (int) view.seqNum(), SessionRejectReason.COMPID_PROBLEM, 0, "CompID problem");
      logoutAndDisconnect(now, "CompID problem");
      return;
    }
    // a held message was checked when it arrived; it can't be blamed for a slow resend
    if (settings.checkLatency() && !draining && !sendingTimeAccurate(now)) {
      reject(now, (int) view.seqNum(), SessionRejectReason.SENDINGTIME_ACCURACY_PROBLEM, 52, "SendingTime accuracy problem");
      logoutAndDisconnect(now, "SendingTime accuracy problem");
      return;
    }
    if (logon) {
      onLogon(now);
      return;
    }
    if (view.isMsgType("4") && !view.booleanValue(123)) {
      onSequenceReset(now); // reset mode ignores MsgSeqNum
      return;
    }

    int seq = (int) view.seqNum();
    int expected = store.nextTargetSeqNum();
    if (seq > expected) {
      if (view.isMsgType("5")) {
        onLogout(now);
        return;
      }
      if (view.isMsgType("2")) {
        onResendRequest(now); // answer theirs even while we wait for ours
      } else {
        held.hold(seq, buf, offset, length); // play it once the gap is filled
      }
      requestResend(now, expected, seq);
      return;
    }
    if (seq < expected) {
      if (view.possDup()) {
        return; // a duplicate from a resend; already processed
      }
      logoutAndDisconnect(now, "MsgSeqNum too low, expecting " + expected + " but received " + seq);
      return;
    }
    dispatch(now, expected);
  }

  /** A message that failed validation: send Reject(3) and move past it. */
  public void onInvalid(long now, Bytes buf, int offset, int length, FieldIndex fields, int reason, int refTag, String text) {
    lastReceived = now;
    view.wrap(buf, offset, length, fields);
    int seq = (int) view.seqNum();
    if (!state.isLoggedOn()) {
      fatal(now, "invalid message before logon: " + text);
      return;
    }
    reject(now, seq, reason, refTag, text);
    if (seq == store.nextTargetSeqNum()) {
      store.setNextTargetSeqNum(seq + 1);
    }
  }

  // SendingTime within MaxLatency of our clock; a PossDup's OrigSendingTime not after its SendingTime
  private boolean sendingTimeAccurate(long now) {
    long sent = view.utcTimestampNanos(52);
    if (sent == UtcTimestamps.INVALID) {
      return true; // a missing or bad SendingTime is the validator's business
    }
    if (now - sent > settings.maxLatencySeconds() * SECOND) {
      return false;
    }
    if (view.possDup()) {
      long orig = view.utcTimestampNanos(122);
      return orig == UtcTimestamps.INVALID || orig <= sent;
    }
    return true;
  }

  private boolean compIdsMatch() {
    CharSequence sender = view.ascii(49);
    if (sender == null || !id.targetCompId().contentEquals(sender)) {
      return false;
    }
    CharSequence target = view.ascii(56);
    return target != null && id.senderCompId().contentEquals(target);
  }

  private void dispatch(long now, int seq) {
    byte type = view.msgType().length() == 1 ? view.msgType().byteAt(0) : 0;
    switch (type) {
      case '0' -> {
        if (pendingTestRequest != null) {
          CharSequence answer = view.ascii(112);
          if (answer != null && pendingTestRequest.contentEquals(answer)) {
            pendingTestRequest = null;
          }
        }
        advance(seq);
      }
      case '1' -> {
        advance(seq);
        header("0", now);
        CharSequence testReqId = view.ascii(112);
        if (testReqId != null) {
          writer.putAscii(112, testReqId);
        }
        sendStored(now);
      }
      case '2' -> {
        advance(seq);
        onResendRequest(now);
      }
      case '3' -> {
        advance(seq);
        handler.onRejectReceived(id, view);
      }
      case '4' -> onGapFill(seq);
      case '5' -> {
        advance(seq);
        onLogout(now);
      }
      default -> {
        advance(seq);
        handler.onApplicationMessage(id, view);
      }
    }
  }

  private void advance(int seq) {
    store.setNextTargetSeqNum(seq + 1);
    if (logonSeqPending != 0 && seq + 1 == logonSeqPending) {
      store.setNextTargetSeqNum(logonSeqPending + 1); // their Logon was processed already
      logonSeqPending = 0;
    }
  }

  private void onLogon(long now) {
    boolean theyReset = view.booleanValue(141);
    if (state == SessionState.AWAITING_LOGON) {
      long hb = view.longValue(108);
      if (hb <= 0) {
        fatal(now, "Logon without a valid HeartBtInt");
        return;
      }
      String refusal = view.has(98) && view.longValue(98) != 0 ? "EncryptMethod not supported" : handler.onLogonRequest(id, view);
      if (refusal != null) {
        header("5", now).putAscii(58, refusal);
        sendStored(now);
        handler.onLogout(id, refusal);
        fatal(now, "logon refused: " + refusal);
        return;
      }
      heartBtIntNanos = hb * SECOND;
      boolean reset = theyReset || settings.resetOnLogon();
      if (reset) {
        store.reset();
      }
      header("A", now).putLong(98, 0).putLong(108, hb);
      if (reset) {
        writer.putBoolean(141, true);
      }
      if (settings.enableNextExpectedMsgSeqNum()) {
        int seq = (int) view.seqNum();
        int expected = store.nextTargetSeqNum();
        writer.putLong(789, seq == expected ? expected + 1 : expected);
      }
      logonSeqSent = sendStored(now);
    } else if (state == SessionState.LOGON_SENT) {
      if (theyReset && !settings.resetOnLogon()) {
        store.setNextTargetSeqNum(1); // they reset; our outbound numbers are already sent
      }
    } else {
      // a Logon while logged on is only legal as a sequence reset (ResetSeqNumFlag=Y)
      if (!theyReset) {
        logoutAndDisconnect(now, "unexpected Logon while logged on");
        return;
      }
      store.reset();
      header("A", now).putLong(98, 0).putLong(108, heartBtIntNanos / SECOND).putBoolean(141, true);
      sendStored(now);
    }
    setState(SessionState.LOGGED_ON);
    handler.onLogon(id);

    int seq = (int) view.seqNum();
    int expected = store.nextTargetSeqNum();
    boolean nextExpected = settings.enableNextExpectedMsgSeqNum() && view.has(789);
    if (seq > expected) {
      if (nextExpected) {
        // they saw our 789 and resend on their own; skip their Logon once the gap closes
        handler.onSequenceGap(id, expected, seq);
        resendTarget = seq;
        logonSeqPending = seq;
      } else {
        requestResend(now, expected, seq);
      }
    } else if (seq < expected) {
      logoutAndDisconnect(now, "MsgSeqNum too low, expecting " + expected + " but received " + seq);
      return;
    } else {
      advance(seq);
    }
    if (nextExpected) {
      replayWhatTheyMissed(now, (int) view.longValue(789));
    }
  }

  /**
   * Their Logon said which of our messages they expect next. Anything we sent before our own
   * Logon that they haven't seen goes out again straight away, no ResendRequest needed.
   */
  private void replayWhatTheyMissed(long now, int theyExpect) {
    // an acceptor's reply Logon is the message they expect; an initiator's Logon was already read
    int inSync = settings.initiator() ? logonSeqSent + 1 : logonSeqSent;
    if (theyExpect > inSync) {
      logoutAndDisconnect(now, "NextExpectedMsgSeqNum " + theyExpect + " is higher than the next we will send (" + inSync + ")");
    } else if (theyExpect < inSync && theyExpect < logonSeqSent) {
      replay(now, theyExpect, logonSeqSent - 1);
    }
  }

  private void onLogout(long now) {
    String reason = view.ascii(58) == null ? "logout" : view.ascii(58).toString();
    if (state != SessionState.LOGOUT_SENT) {
      header("5", now);
      sendStored(now);
    }
    if (settings.resetOnLogout()) {
      store.reset();
    }
    handler.onLogout(id, reason);
    handler.disconnect("logout");
    setState(SessionState.DISCONNECTED);
  }

  private void onSequenceReset(long now) {
    long newSeq = view.longValue(36);
    int expected = store.nextTargetSeqNum();
    if (newSeq <= 0) {
      reject(now, (int) view.seqNum(), SessionRejectReason.REQUIRED_TAG_MISSING, 36, "NewSeqNo missing");
      return;
    }
    if (newSeq < expected) {
      reject(now, (int) view.seqNum(), SessionRejectReason.VALUE_IS_INCORRECT, 36, "NewSeqNo below expected " + expected);
      return;
    }
    store.setNextTargetSeqNum((int) newSeq);
  }

  private void onGapFill(int seq) {
    long newSeq = view.longValue(36);
    if (newSeq > seq) {
      store.setNextTargetSeqNum((int) newSeq);
    } else {
      advance(seq);
    }
  }

  // --- resend -------------------------------------------------------------------------------

  private void requestResend(long now, int from, int received) {
    if (resendTarget != 0) {
      // already waiting: the open request (or its later chunks) will cover this one too
      resendTarget = Math.max(resendTarget, received);
      return;
    }
    handler.onSequenceGap(id, from, received);
    resendTarget = received;
    sendResendRequest(now, from);
  }

  // one ResendRequest: everything up to the end, or the next ResendRequestChunkSize messages
  private void sendResendRequest(long now, int from) {
    int chunk = settings.resendRequestChunkSize();
    int end = chunk > 0 ? Math.min(from + chunk - 1, resendTarget - 1) : 0;
    resendChunkEnd = end;
    header("2", now).putLong(7, from).putLong(16, end > 0 ? end : fix40or41 ? 999_999 : 0);
    sendStored(now);
  }

  /** After progress: done with the gap, or time to ask for the next chunk. */
  private void continueResend(long now) {
    if (resendTarget == 0) {
      return;
    }
    int next = store.nextTargetSeqNum();
    if (next > resendTarget) {
      resendTarget = 0;
      resendChunkEnd = 0;
    } else if (resendChunkEnd != 0 && next > resendChunkEnd && next < resendTarget) {
      sendResendRequest(now, next);
    }
  }

  /** Replays held messages that are now in sequence; drops ones a gap fill skipped over. */
  private void drainHeld(long now) {
    draining = true;
    try {
      while (!held.isEmpty() && state.isLoggedOn()) {
        int seq = held.firstSeq();
        int expected = store.nextTargetSeqNum();
        if (seq < expected) {
          held.dropFirst(); // a gap fill or a PossDup copy covered it
        } else if (seq == expected) {
          int len = held.takeFirst(heldMessage);
          if (tokenizer.tokenize(heldMessage, 0, len, heldFields) < 0) {
            continue; // can't happen for something that was valid when held
          }
          process(now, heldMessage, 0, len, heldFields);
          continueResend(now);
        } else {
          break; // still a gap in front of it
        }
      }
    } finally {
      draining = false;
    }
  }

  private final MessageStore.Visitor replayVisitor = this::replayOne;

  private void onResendRequest(long now) {
    long begin = view.longValue(7);
    long endRequested = view.longValue(16);
    int last = store.nextSenderSeqNum() - 1;
    if (begin <= 0 || begin > last + 1) {
      return; // nothing we could send
    }
    // EndSeqNo 0 means "everything" (FIX 4.2+); FIX 4.0/4.1 counterparties send 999999
    int end = endRequested == 0 ? last : (int) endRequested;
    replay(now, (int) begin, end);
  }

  /** Sends {@code begin..end} again: application messages as PossDup copies, the rest as gap fills. */
  private void replay(long now, int begin, int end) {
    replayNow = now;
    replayCursor = begin;
    replayGapStart = -1;
    store.get(begin, end, replayVisitor);
    if (replayGapStart < 0 && replayCursor <= end) {
      replayGapStart = replayCursor;
    }
    if (replayGapStart >= 0) {
      gapFill(now, replayGapStart, end + 1);
    }
  }

  private void replayOne(int seq, Bytes buf, int offset, int length) {
    if (seq > replayCursor && replayGapStart < 0) {
      replayGapStart = replayCursor; // nothing stored for these: fill them
    }
    replayCursor = seq + 1;
    boolean skip = tokenizer.tokenize(buf, offset, length, storedFields) < 0 || isAdmin(buf, storedFields);
    if (!skip) {
      storedView.wrap(buf, offset, length, storedFields);
      skip = !handler.onResend(id, storedView); // the application may veto stale messages
    }
    if (skip) {
      if (replayGapStart < 0) {
        replayGapStart = seq; // session messages are never resent, only skipped
      }
      return;
    }
    if (replayGapStart >= 0) {
      gapFill(replayNow, replayGapStart, seq);
      replayGapStart = -1;
    }
    int n = stamper.restamp(buf, offset, length, storedFields, replayNow, resendOut, 0);
    if (n > 0) {
      handler.send(resendOut, 0, n);
      lastSent = replayNow;
    }
  }

  private static boolean isAdmin(Bytes buf, FieldIndex fields) {
    int i = fields.indexOf(35);
    if (i < 0 || fields.valueLength(i) != 1) {
      return false;
    }
    byte t = buf.getByte(fields.valueOffset(i));
    return t == '0' || t == '1' || t == '2' || t == '3' || t == '4' || t == '5' || t == 'A';
  }

  /** SequenceReset-GapFill sent as {@code seq}, telling them the next number is {@code newSeq}. */
  private void gapFill(long now, int seq, int newSeq) {
    writer.begin(out, 0, id.beginString(), "4")
        .putAscii(49, id.senderCompId())
        .putAscii(56, id.targetCompId())
        .putLong(34, seq)
        .putBoolean(43, true)
        .putUtcTimestamp(52, now, TimestampPrecision.MILLIS)
        .putUtcTimestamp(122, now, TimestampPrecision.MILLIS)
        .putBoolean(123, true)
        .putLong(36, newSeq);
    int len = writer.finish();
    handler.send(out, writer.messageOffset(), len);
    lastSent = now;
  }

  // --- outbound -----------------------------------------------------------------------------

  /**
   * Starts an application message with the standard header filled in; add the body to the
   * returned writer and call {@link #send(long)}. Only while logged on.
   */
  public MessageWriter newMessage(CharSequence msgType, long now) {
    if (!state.isLoggedOn()) {
      throw new IllegalStateException(id + " is not logged on (" + state + ")");
    }
    if (messageOpen) {
      throw new IllegalStateException("previous message not sent yet");
    }
    messageOpen = true;
    return header(msgType, now);
  }

  /** Finishes, stores and sends the message started with {@link #newMessage}; returns its MsgSeqNum. */
  public int send(long now) {
    if (!messageOpen) {
      throw new IllegalStateException("no message started");
    }
    messageOpen = false;
    return sendStored(now);
  }

  /**
   * Sends a BusinessMessageReject(35=j) for an application message we can't or won't handle -
   * an unsupported MsgType, an unknown security, a missing conditionally required field. Not for
   * session-level problems, which get a Reject(3). FIX 4.2 and later.
   *
   * @param businessRejectRefId the referenced message's own ID (ClOrdID, QuoteReqID...), or null
   */
  public int rejectBusinessMessage(
      long now, int refSeqNum, CharSequence refMsgType, int reason, CharSequence businessRejectRefId, CharSequence text) {
    if (fix40or41) {
      throw new UnsupportedOperationException("BusinessMessageReject needs FIX 4.2 or later");
    }
    MessageWriter w = newMessage("j", now).putLong(45, refSeqNum).putAscii(372, refMsgType);
    if (businessRejectRefId != null) {
      w.putAscii(379, businessRejectRefId);
    }
    w.putLong(380, reason);
    if (text != null) {
      w.putAscii(58, text);
    }
    return send(now);
  }

  /** Starts a polite logout: Logout out now, disconnect on their reply or after LogoutTimeout. */
  public void logout(long now, String text) {
    if (!state.isConnected()) {
      return;
    }
    header("5", now);
    if (text != null) {
      writer.putAscii(58, text);
    }
    sendStored(now);
    logoutSentAt = now;
    setState(SessionState.LOGOUT_SENT);
  }

  private MessageWriter header(CharSequence msgType, long now) {
    return writer.begin(out, 0, id.beginString(), msgType)
        .putAscii(49, id.senderCompId())
        .putAscii(56, id.targetCompId())
        .putLong(34, store.nextSenderSeqNum())
        .putUtcTimestamp(52, now, TimestampPrecision.MILLIS);
  }

  private int sendStored(long now) {
    int seq = store.nextSenderSeqNum();
    int len = writer.finish();
    store.store(seq, out, writer.messageOffset(), len);
    store.setNextSenderSeqNum(seq + 1);
    handler.send(out, writer.messageOffset(), len);
    lastSent = now;
    return seq;
  }

  private void reject(long now, int refSeqNum, int reason, int refTag, String text) {
    header("3", now).putLong(45, refSeqNum);
    if (!fix40or41) {
      if (refTag > 0) {
        writer.putLong(371, refTag);
      }
      CharSequence refType = view.msgType();
      if (refType.length() > 0) {
        writer.putAscii(372, refType);
      }
      writer.putLong(373, reason);
    }
    if (text != null) {
      writer.putAscii(58, text);
    }
    sendStored(now);
    handler.onRejectSent(id, refSeqNum, reason, refTag, text);
  }

  private void logoutAndDisconnect(long now, String text) {
    logout(now, text);
    handler.onLogout(id, text);
    handler.disconnect(text);
    setState(SessionState.DISCONNECTED);
  }

  private void fatal(long now, String reason) {
    handler.disconnect(reason);
    setState(SessionState.DISCONNECTED);
  }

  // --- time ---------------------------------------------------------------------------------

  /** Heartbeats, TestRequests and timeouts. Call it at least a few times per second. */
  public void onTimer(long now) {
    switch (state) {
      case LOGON_SENT, AWAITING_LOGON -> {
        if (now - connectedAt >= settings.logonTimeoutSeconds() * SECOND) {
          fatal(now, "logon timeout");
        }
      }
      case LOGOUT_SENT -> {
        if (now - logoutSentAt >= settings.logoutTimeoutSeconds() * SECOND) {
          handler.onLogout(id, "logout timeout");
          fatal(now, "logout timeout");
        }
      }
      case LOGGED_ON -> heartbeatCheck(now);
      default -> {}
    }
  }

  private void heartbeatCheck(long now) {
    long silence = (long) (heartBtIntNanos * (1 + settings.testRequestDelayMultiplier()));
    if (pendingTestRequest != null && lastReceived > testRequestSentAt) {
      // anything heard since proves they're alive, even if the answer itself was lost in a gap
      pendingTestRequest = null;
    }
    if (pendingTestRequest != null) {
      if (now - testRequestSentAt >= silence) {
        handler.onLogout(id, "no response to TestRequest");
        fatal(now, "no response to TestRequest " + pendingTestRequest);
        return;
      }
    } else if (now - lastReceived >= silence) {
      pendingTestRequest = "TEST-" + (++testRequestCounter);
      header("1", now).putAscii(112, pendingTestRequest);
      sendStored(now);
      testRequestSentAt = now;
      return;
    }
    if (now - lastSent >= heartBtIntNanos) {
      header("0", now);
      sendStored(now);
    }
  }

  // --- state --------------------------------------------------------------------------------

  private void setState(SessionState next) {
    SessionState prev = state;
    if (prev != next) {
      state = next;
      handler.onStateChange(id, prev, next);
    }
  }

  public SessionState state() {
    return state;
  }

  public SessionId id() {
    return id;
  }

  public MessageStore store() {
    return store;
  }

  /** The heartbeat interval in use, after negotiation. */
  public int heartBtIntSeconds() {
    return (int) (heartBtIntNanos / SECOND);
  }

  /** True while we wait for the counterparty to fill a gap we asked about. */
  public boolean isResending() {
    return resendTarget != 0;
  }

  /** Messages waiting for a gap to be filled. */
  public int heldMessages() {
    return held.size();
  }
}
