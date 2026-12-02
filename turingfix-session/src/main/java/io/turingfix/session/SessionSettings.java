package io.turingfix.session;

import java.util.Locale;
import java.util.Map;

/**
 * Per-session settings, with QuickFIX/J's key names and defaults so existing config files work:
 *
 * <table>
 *   <tr><th>key</th><th>default</th></tr>
 *   <tr><td>ConnectionType</td><td>initiator | acceptor (required)</td></tr>
 *   <tr><td>BeginString, SenderCompID, TargetCompID</td><td>(required)</td></tr>
 *   <tr><td>HeartBtInt</td><td>30 (seconds; acceptors take the initiator's value)</td></tr>
 *   <tr><td>TestRequestDelayMultiplier</td><td>0.5 (TestRequest after HeartBtInt x 1.5 of silence)</td></tr>
 *   <tr><td>LogonTimeout / LogoutTimeout</td><td>10 / 2 seconds</td></tr>
 *   <tr><td>ResetOnLogon, ResetOnLogout, ResetOnDisconnect</td><td>N</td></tr>
 *   <tr><td>CheckCompID</td><td>Y</td></tr>
 *   <tr><td>ResendRequestChunkSize</td><td>0 (ask for the whole gap at once)</td></tr>
 *   <tr><td>EnableNextExpectedMsgSeqNum</td><td>N (tag 789 on Logon, FIX 4.4+)</td></tr>
 *   <tr><td>CheckLatency / MaxLatency</td><td>Y / 120 seconds (SendingTime accuracy)</td></tr>
 * </table>
 */
public record SessionSettings(
    SessionId id,
    boolean initiator,
    int heartBtIntSeconds,
    double testRequestDelayMultiplier,
    int logonTimeoutSeconds,
    int logoutTimeoutSeconds,
    boolean resetOnLogon,
    boolean resetOnLogout,
    boolean resetOnDisconnect,
    boolean checkCompId,
    int resendRequestChunkSize,
    boolean enableNextExpectedMsgSeqNum,
    boolean checkLatency,
    int maxLatencySeconds) {

  public SessionSettings {
    if (heartBtIntSeconds <= 0) {
      throw new IllegalArgumentException("HeartBtInt must be positive");
    }
    if (resendRequestChunkSize < 0 || maxLatencySeconds <= 0) {
      throw new IllegalArgumentException("ResendRequestChunkSize must be >= 0 and MaxLatency > 0");
    }
  }

  public static SessionSettings initiator(SessionId id, int heartBtInt) {
    return new SessionSettings(id, true, heartBtInt, 0.5, 10, 2, false, false, false, true, 0, false, true, 120);
  }

  public static SessionSettings acceptor(SessionId id) {
    return new SessionSettings(id, false, 30, 0.5, 10, 2, false, false, false, true, 0, false, true, 120);
  }

  public SessionSettings withResetOnLogon(boolean reset) {
    return new SessionSettings(
        id, initiator, heartBtIntSeconds, testRequestDelayMultiplier, logonTimeoutSeconds, logoutTimeoutSeconds, reset, resetOnLogout,
        resetOnDisconnect, checkCompId, resendRequestChunkSize, enableNextExpectedMsgSeqNum, checkLatency, maxLatencySeconds);
  }

  public SessionSettings withResendRequestChunkSize(int chunk) {
    return new SessionSettings(
        id, initiator, heartBtIntSeconds, testRequestDelayMultiplier, logonTimeoutSeconds, logoutTimeoutSeconds, resetOnLogon, resetOnLogout,
        resetOnDisconnect, checkCompId, chunk, enableNextExpectedMsgSeqNum, checkLatency, maxLatencySeconds);
  }

  public SessionSettings withNextExpectedMsgSeqNum(boolean enable) {
    return new SessionSettings(
        id, initiator, heartBtIntSeconds, testRequestDelayMultiplier, logonTimeoutSeconds, logoutTimeoutSeconds, resetOnLogon, resetOnLogout,
        resetOnDisconnect, checkCompId, resendRequestChunkSize, enable, checkLatency, maxLatencySeconds);
  }

  public SessionSettings withLatencyCheck(boolean check, int maxSeconds) {
    return new SessionSettings(
        id, initiator, heartBtIntSeconds, testRequestDelayMultiplier, logonTimeoutSeconds, logoutTimeoutSeconds, resetOnLogon, resetOnLogout,
        resetOnDisconnect, checkCompId, resendRequestChunkSize, enableNextExpectedMsgSeqNum, check, maxSeconds);
  }

  public static SessionSettings from(Map<String, String> s) {
    SessionId id = new SessionId(required(s, "BeginString"), required(s, "SenderCompID"), required(s, "TargetCompID"));
    String type = required(s, "ConnectionType").trim().toLowerCase(Locale.ROOT);
    if (!type.equals("initiator") && !type.equals("acceptor")) {
      throw new IllegalArgumentException("ConnectionType must be initiator or acceptor, not " + type);
    }
    return new SessionSettings(
        id,
        type.equals("initiator"),
        Integer.parseInt(s.getOrDefault("HeartBtInt", "30")),
        Double.parseDouble(s.getOrDefault("TestRequestDelayMultiplier", "0.5")),
        Integer.parseInt(s.getOrDefault("LogonTimeout", "10")),
        Integer.parseInt(s.getOrDefault("LogoutTimeout", "2")),
        flag(s, "ResetOnLogon"),
        flag(s, "ResetOnLogout"),
        flag(s, "ResetOnDisconnect"),
        !"N".equalsIgnoreCase(s.getOrDefault("CheckCompID", "Y")),
        Integer.parseInt(s.getOrDefault("ResendRequestChunkSize", "0")),
        flag(s, "EnableNextExpectedMsgSeqNum"),
        !"N".equalsIgnoreCase(s.getOrDefault("CheckLatency", "Y")),
        Integer.parseInt(s.getOrDefault("MaxLatency", "120")));
  }

  private static String required(Map<String, String> s, String key) {
    String v = s.get(key);
    if (v == null || v.isBlank()) {
      throw new IllegalArgumentException("missing setting " + key);
    }
    return v.trim();
  }

  private static boolean flag(Map<String, String> s, String key) {
    return "Y".equalsIgnoreCase(s.getOrDefault(key, "N").trim());
  }
}
