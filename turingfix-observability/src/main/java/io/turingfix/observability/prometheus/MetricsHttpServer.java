package io.turingfix.observability.prometheus;

import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import io.turingfix.observability.metrics.MetricRegistry;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.zip.GZIPOutputStream;

/**
 * Small HTTP endpoint on the JDK's built-in server, one daemon thread, nothing on the trading
 * threads:
 *
 * <ul>
 *   <li>{@code GET /metrics} - Prometheus text format (gzip if the scraper asks for it)
 *   <li>{@code GET /health} - 200 "OK" if every liveness check passes, else 503 with reasons
 *   <li>{@code GET /ready} - same for readiness checks (e.g. sessions logged on)
 * </ul>
 *
 * Point Prometheus at it with the shipped {@code observability/prometheus/prometheus.yml}.
 */
public final class MetricsHttpServer implements AutoCloseable {

  private final MetricRegistry registry;
  private final HttpServer server;
  private final ExecutorService executor;
  private final Map<String, HealthCheck> liveness = new LinkedHashMap<>();
  private final Map<String, HealthCheck> readiness = new LinkedHashMap<>();

  private MetricsHttpServer(MetricRegistry registry, InetSocketAddress address) throws IOException {
    this.registry = registry;
    this.server = HttpServer.create(address, 16);
    this.executor =
        Executors.newSingleThreadExecutor(
            r -> {
              Thread t = new Thread(r, "turingfix-metrics-http");
              t.setDaemon(true);
              return t;
            });
    server.setExecutor(executor);
    server.createContext("/metrics", this::metrics);
    server.createContext("/health", ex -> health(ex, liveness));
    server.createContext("/ready", ex -> health(ex, readiness));
  }

  /** Starts listening; port 0 picks a free port (see {@link #port()}). */
  public static MetricsHttpServer start(MetricRegistry registry, String host, int port) throws IOException {
    MetricsHttpServer s = new MetricsHttpServer(registry, new InetSocketAddress(host, port));
    s.server.start();
    return s;
  }

  public int port() {
    return server.getAddress().getPort();
  }

  public synchronized MetricsHttpServer addLivenessCheck(String name, HealthCheck check) {
    liveness.put(name, check);
    return this;
  }

  public synchronized MetricsHttpServer addReadinessCheck(String name, HealthCheck check) {
    readiness.put(name, check);
    return this;
  }

  private void metrics(HttpExchange ex) throws IOException {
    if (!"GET".equals(ex.getRequestMethod()) && !"HEAD".equals(ex.getRequestMethod())) {
      send(ex, 405, "text/plain", "GET only\n".getBytes(StandardCharsets.UTF_8), false);
      return;
    }
    byte[] body = PrometheusTextFormat.write(registry).getBytes(StandardCharsets.UTF_8);
    String accept = ex.getRequestHeaders().getFirst("Accept-Encoding");
    boolean gzip = accept != null && accept.contains("gzip");
    send(ex, 200, PrometheusTextFormat.CONTENT_TYPE, body, gzip);
  }

  private void health(HttpExchange ex, Map<String, HealthCheck> checks) throws IOException {
    StringBuilder problems = new StringBuilder();
    synchronized (this) {
      for (Map.Entry<String, HealthCheck> e : checks.entrySet()) {
        String p;
        try {
          p = e.getValue().problem();
        } catch (RuntimeException failure) {
          p = "check failed: " + failure;
        }
        if (p != null && !p.isEmpty()) {
          problems.append(e.getKey()).append(": ").append(p).append('\n');
        }
      }
    }
    boolean ok = problems.isEmpty();
    byte[] body = (ok ? "OK\n" : problems.toString()).getBytes(StandardCharsets.UTF_8);
    send(ex, ok ? 200 : 503, "text/plain; charset=utf-8", body, false);
  }

  private static void send(HttpExchange ex, int status, String type, byte[] body, boolean gzip) throws IOException {
    try (ex) {
      byte[] payload = body;
      if (gzip) {
        ByteArrayOutputStream buf = new ByteArrayOutputStream(body.length / 4 + 64);
        try (GZIPOutputStream z = new GZIPOutputStream(buf)) {
          z.write(body);
        }
        payload = buf.toByteArray();
        ex.getResponseHeaders().set("Content-Encoding", "gzip");
      }
      ex.getResponseHeaders().set("Content-Type", type);
      boolean head = "HEAD".equals(ex.getRequestMethod());
      ex.sendResponseHeaders(status, head ? -1 : payload.length);
      if (!head) {
        try (OutputStream out = ex.getResponseBody()) {
          out.write(payload);
        }
      }
    }
  }

  @Override
  public void close() {
    server.stop(0);
    executor.shutdownNow();
  }
}
