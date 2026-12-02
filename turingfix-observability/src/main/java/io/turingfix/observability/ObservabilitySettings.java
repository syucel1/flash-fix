package io.turingfix.observability;

import java.nio.file.Path;
import java.util.Locale;
import java.util.Map;

/**
 * Observability settings, read from the same key/value session settings as everything else
 * (QuickFIX/J style; keys are case-sensitive):
 *
 * <table>
 *   <tr><th>key</th><th>default</th><th></th></tr>
 *   <tr><td>ServiceName</td><td>turingfix</td><td>ECS service.name, metric prefix</td></tr>
 *   <tr><td>NodeName</td><td>host name</td><td>ECS service.node.name, {@code node} label</td></tr>
 *   <tr><td>MetricsEnabled</td><td>Y</td><td></td></tr>
 *   <tr><td>MetricsHost / MetricsPort</td><td>0.0.0.0 / 9464</td><td>Prometheus endpoint</td></tr>
 *   <tr><td>JvmMetrics</td><td>Y</td><td>GC, heap, threads</td></tr>
 *   <tr><td>MessageLogFile</td><td>(off)</td><td>ECS NDJSON for Filebeat</td></tr>
 *   <tr><td>MessageLogMaxBytes / MessageLogMaxFiles</td><td>256 MiB / 10</td><td></td></tr>
 *   <tr><td>MessageLogFields / MessageLogRaw</td><td>Y / Y</td><td>fix.fields, fix.raw</td></tr>
 *   <tr><td>RecordingDirectory</td><td>(off)</td><td>binary flight recorder</td></tr>
 *   <tr><td>RecordingSegmentSize / RecordingMaxSegments</td><td>64 MiB / 32</td><td></td></tr>
 * </table>
 */
public record ObservabilitySettings(
    String serviceName,
    String nodeName,
    boolean metricsEnabled,
    String metricsHost,
    int metricsPort,
    boolean jvmMetrics,
    Path messageLogFile,
    long messageLogMaxBytes,
    int messageLogMaxFiles,
    boolean messageLogFields,
    boolean messageLogRaw,
    Path recordingDirectory,
    int recordingSegmentSize,
    int recordingMaxSegments) {

  public static ObservabilitySettings defaults() {
    return from(Map.of());
  }

  public static ObservabilitySettings from(Map<String, String> s) {
    return new ObservabilitySettings(
        s.getOrDefault("ServiceName", "turingfix"),
        s.getOrDefault("NodeName", hostName()),
        flag(s, "MetricsEnabled", true),
        s.getOrDefault("MetricsHost", "0.0.0.0"),
        Integer.parseInt(s.getOrDefault("MetricsPort", "9464")),
        flag(s, "JvmMetrics", true),
        path(s.get("MessageLogFile")),
        size(s.getOrDefault("MessageLogMaxBytes", "256m")),
        Integer.parseInt(s.getOrDefault("MessageLogMaxFiles", "10")),
        flag(s, "MessageLogFields", true),
        flag(s, "MessageLogRaw", true),
        path(s.get("RecordingDirectory")),
        (int) size(s.getOrDefault("RecordingSegmentSize", "64m")),
        Integer.parseInt(s.getOrDefault("RecordingMaxSegments", "32")));
  }

  private static boolean flag(Map<String, String> s, String key, boolean def) {
    String v = s.get(key);
    if (v == null) {
      return def;
    }
    return switch (v.trim().toUpperCase(Locale.ROOT)) {
      case "Y", "YES", "TRUE" -> true;
      case "N", "NO", "FALSE" -> false;
      default -> throw new IllegalArgumentException(key + " must be Y or N, not " + v);
    };
  }

  private static Path path(String v) {
    return v == null || v.isBlank() ? null : Path.of(v.trim());
  }

  /** "65536", "64k", "64m", "1g" (binary units). */
  static long size(String v) {
    String t = v.trim().toLowerCase(Locale.ROOT);
    long mult = 1;
    char last = t.charAt(t.length() - 1);
    if (last == 'k' || last == 'm' || last == 'g') {
      mult = last == 'k' ? 1024 : last == 'm' ? 1024 * 1024 : 1024L * 1024 * 1024;
      t = t.substring(0, t.length() - 1);
    }
    return Long.parseLong(t.trim()) * mult;
  }

  private static String hostName() {
    try {
      return java.net.InetAddress.getLocalHost().getHostName();
    } catch (java.io.IOException e) {
      return "localhost";
    }
  }
}
