package io.turingfix.observability;

import static org.assertj.core.api.Assertions.assertThat;

import io.turingfix.dictionary.BundledDictionaries;
import io.turingfix.dictionary.Version;
import io.turingfix.observability.demo.TrafficDemo;
import io.turingfix.observability.logging.JsonCheck;
import io.turingfix.observability.metrics.MetricRegistry;
import io.turingfix.observability.metrics.MetricType;
import io.turingfix.observability.prometheus.PrometheusTextFormat;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Stream;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * Keeps the shipped deployment files honest: every JSON file parses, and every metric the
 * dashboards and alert rules query is one the code actually exports. Renaming a metric without
 * updating Grafana fails here instead of in front of an operator.
 */
class DeploymentConfigTest {

  private static final Path STACK = Path.of("..", "observability");
  private static final Pattern METRIC = Pattern.compile("turingfix_[a-z0-9_]+");

  @TempDir static Path tmp;
  private static Set<String> exported;
  private static String sampleMessageLine;

  @BeforeAll
  static void runTheDemoBriefly() throws Exception {
    Map<String, String> settings = new HashMap<>();
    settings.put("MetricsPort", "0");
    settings.put("MetricsHost", "127.0.0.1");
    settings.put("MessageLogFile", tmp.resolve("logs/turingfix-messages.ndjson").toString());
    settings.put("RecordingDirectory", tmp.resolve("recordings").toString());
    settings.put("RecordingSegmentSize", "1m");
    settings.put("NodeName", "test");
    exported = new TreeSet<>();
    try (Observability obs = Observability.start(ObservabilitySettings.from(settings), BundledDictionaries.load(Version.FIX44))) {
      TrafficDemo demo = TrafficDemo.create(obs, BundledDictionaries.load(Version.FIX44));
      for (int i = 0; i < 2000; i++) {
        demo.step();
      }
      // ring metrics come from the engine; register a pair so the names exist here too
      io.turingfix.observability.codec.RingMetrics.register(obs.registry(), "test", io.turingfix.core.ring.OneToOneRing.allocate(4096));
      for (MetricRegistry.Family f : obs.registry().families()) {
        exported.add(f.name());
        if (f.type() == MetricType.HISTOGRAM) {
          exported.add(f.name() + "_bucket");
          exported.add(f.name() + "_sum");
          exported.add(f.name() + "_count");
        }
      }
      assertThat(PrometheusTextFormat.write(obs.registry())).contains("turingfix_fix_messages_total");
    }
    try (Stream<String> lines = Files.lines(tmp.resolve("logs/turingfix-messages.ndjson"))) {
      sampleMessageLine = lines.filter(l -> l.contains("\"fix-message-in\"")).findFirst().orElseThrow();
    }
  }

  private static Set<String> metricsIn(Path file) throws IOException {
    Set<String> out = new TreeSet<>();
    Matcher m = METRIC.matcher(Files.readString(file));
    while (m.find()) {
      out.add(m.group());
    }
    return out;
  }

  @Test
  void jsonFilesParse() throws IOException {
    for (String f :
        new String[] {
          "elasticsearch/index-template.json",
          "elasticsearch/ingest-pipeline.json",
          "elasticsearch/ilm-policy.json",
          "grafana/dashboards/turingfix-overview.json",
          "grafana/dashboards/turingfix-latency.json"
        }) {
      assertThat(JsonCheck.parse(Files.readString(STACK.resolve(f)))).as(f).isNotNull();
    }
    for (String line : Files.readAllLines(STACK.resolve("kibana/turingfix-saved-objects.ndjson"))) {
      Map<String, Object> obj = JsonCheck.object(line);
      assertThat(obj.get("type")).isIn("index-pattern", "search", "dashboard");
    }
  }

  @Test
  void dashboardsOnlyUseExportedMetrics() throws IOException {
    Set<String> used = new TreeSet<>();
    used.addAll(metricsIn(STACK.resolve("grafana/dashboards/turingfix-overview.json")));
    used.addAll(metricsIn(STACK.resolve("grafana/dashboards/turingfix-latency.json")));
    assertThat(used).isNotEmpty();
    assertThat(exported).containsAll(used);
  }

  @Test
  void alertRulesOnlyUseExportedMetrics() throws IOException {
    Set<String> used = metricsIn(STACK.resolve("prometheus/alerts.yml"));
    assertThat(used).contains("turingfix_jvm_gc_collections_total", "turingfix_fix_rejects_total");
    assertThat(exported).containsAll(used);
  }

  @Test
  @SuppressWarnings("unchecked")
  void indexTemplateMapsTheFixFieldsWeLog() throws IOException {
    Map<String, Object> template = JsonCheck.object(Files.readString(STACK.resolve("elasticsearch/index-template.json")));
    Map<String, Object> mapped = (Map<String, Object>) JsonCheck.get(template, "template.mappings.properties.fix.properties");
    Map<String, Object> doc = JsonCheck.object(sampleMessageLine);
    Map<String, Object> fix = (Map<String, Object>) doc.get("fix");
    assertThat(mapped.keySet()).containsAll(fix.keySet());
    assertThat(JsonCheck.get(template, "template.mappings.properties.fix.properties.fields.type")).isEqualTo("flattened");
    assertThat(JsonCheck.get(template, "template.mappings.properties.@timestamp.type")).isEqualTo("date_nanos");
  }

  @Test
  void kibanaSearchesPointAtTheDataView() throws IOException {
    for (String line : Files.readAllLines(STACK.resolve("kibana/turingfix-saved-objects.ndjson"))) {
      Map<String, Object> obj = JsonCheck.object(line);
      if ("search".equals(obj.get("type"))) {
        assertThat(line).contains("\"id\":\"turingfix-logs\"");
        String source = (String) JsonCheck.get(obj, "attributes.kibanaSavedObjectMeta.searchSourceJSON");
        assertThat(JsonCheck.parse(source)).isNotNull();
      }
    }
  }
}
