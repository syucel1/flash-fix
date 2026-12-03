package io.turingfix.session;

import io.turingfix.core.buffer.Bytes;
import io.turingfix.tagvalue.MessageView;

/**
 * What a {@link Session} tells the outside world. The I/O methods are required; the
 * notifications have empty defaults.
 */
public interface SessionHandler {

  /** Put these bytes on the wire. Valid only during the call. */
  void send(Bytes buffer, int offset, int length);

  /** Close the connection (after a Logout, a timeout or a fatal protocol error). */
  void disconnect(String reason);

  /**
   * Gatekeeper for an incoming Logon (acceptors): passwords in 553/554, an IP allow-list, a
   * maintenance window. Return null to accept, or the reason to refuse - it goes back in the
   * Logout's Text(58) before the connection is closed.
   */
  default String onLogonRequest(SessionId id, MessageView logon) {
    return null;
  }

  default void onLogon(SessionId id) {}

  default void onLogout(SessionId id, String reason) {}

  /** An application message, in sequence, not a duplicate. The view is valid only during the call. */
  default void onApplicationMessage(SessionId id, MessageView message) {}

  /**
   * About to resend one of our application messages for a ResendRequest. Return false to skip it
   * (it's covered by a gap fill instead) - QuickFIX/J's DoNotSend, used for orders that would be
   * stale by now. The view is the stored copy, valid only during the call.
   */
  default boolean onResend(SessionId id, MessageView message) {
    return true;
  }

  /** We sent a Reject(3) for an inbound message. */
  default void onRejectSent(SessionId id, int refSeqNum, int reason, int refTag, String text) {}

  /** The counterparty rejected one of ours. */
  default void onRejectReceived(SessionId id, MessageView reject) {}

  /** A sequence gap: we expected {@code expected} and got {@code received}; a ResendRequest is out. */
  default void onSequenceGap(SessionId id, int expected, int received) {}

  default void onStateChange(SessionId id, SessionState from, SessionState to) {}
}
