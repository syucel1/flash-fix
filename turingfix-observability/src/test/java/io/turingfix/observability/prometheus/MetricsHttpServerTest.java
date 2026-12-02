package io.turingfix.observability.prometheus;

import static org.assertj.core.api.Assertions.assertThat;

import io.turingfix.observability.metrics.MetricRegistry;
import java.io.ByteArrayInputStream;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.util.zip.GZIPInputStream;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

class MetricsHttpServerTest {

  private final MetricRegistry registry = new MetricRegistry("turingfix_", io.turingfix.observability.metrics.Labels.NONE);
  private final HttpClient client = HttpClient.newHttpClient();
  private MetricsHttpServer server;

  @BeforeEach
  void start() throws Exception {
    registry.counter("messages_total", "Messages").add(5);
    server = MetricsHttpServer.start(registry, "127.0.0.1", 0);
  }

  @AfterEach
  void stop() {
    server.close();
  }

  private HttpResponse<String> get(String path) throws Exception {
    return client.send(HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + server.port() + path)).build(), HttpResponse.BodyHandlers.ofString());
  }

  @Test
  void servesMetrics() throws Exception {
    HttpResponse<String> r = get("/metrics");
    assertThat(r.statusCode()).isEqualTo(200);
    assertThat(r.headers().firstValue("Content-Type")).contains(PrometheusTextFormat.CONTENT_TYPE);
    assertThat(r.body()).contains("turingfix_messages_total 5\n");
  }

  @Test
  void gzipWhenAsked() throws Exception {
    HttpResponse<byte[]> r =
        client.send(
            HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + server.port() + "/metrics")).header("Accept-Encoding", "gzip").build(),
            HttpResponse.BodyHandlers.ofByteArray());
    assertThat(r.headers().firstValue("Content-Encoding")).contains("gzip");
    String body = new String(new GZIPInputStream(new ByteArrayInputStream(r.body())).readAllBytes(), StandardCharsets.UTF_8);
    assertThat(body).isEqualTo(PrometheusTextFormat.write(registry));
  }

  @Test
  void healthAndReadiness() throws Exception {
    boolean[] loggedOn = {false};
    server.addReadinessCheck("sessions", () -> loggedOn[0] ? null : "0 of 2 sessions logged on");
    server.addLivenessCheck("broken", () -> {
      throw new IllegalStateException("boom");
    });
    assertThat(get("/ready").statusCode()).isEqualTo(503);
    assertThat(get("/ready").body()).isEqualTo("sessions: 0 of 2 sessions logged on\n");
    loggedOn[0] = true;
    assertThat(get("/ready").statusCode()).isEqualTo(200);
    assertThat(get("/health").statusCode()).isEqualTo(503);
    assertThat(get("/health").body()).contains("broken: check failed");
  }

  @Test
  void onlyGet() throws Exception {
    HttpResponse<String> r =
        client.send(
            HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + server.port() + "/metrics")).POST(HttpRequest.BodyPublishers.noBody()).build(),
            HttpResponse.BodyHandlers.ofString());
    assertThat(r.statusCode()).isEqualTo(405);
  }
}
