package io.turingfix.session;

/** Where a session is in its life. */
public enum SessionState {
  /** No connection. */
  DISCONNECTED,
  /** Initiator: connected, our Logon is out, waiting for theirs. */
  LOGON_SENT,
  /** Acceptor: connected, waiting for the counterparty's Logon. */
  AWAITING_LOGON,
  /** Logged on; application messages flow. */
  LOGGED_ON,
  /** We sent Logout and wait for the reply (or the timeout). */
  LOGOUT_SENT;

  public boolean isLoggedOn() {
    return this == LOGGED_ON;
  }

  public boolean isConnected() {
    return this != DISCONNECTED;
  }
}
