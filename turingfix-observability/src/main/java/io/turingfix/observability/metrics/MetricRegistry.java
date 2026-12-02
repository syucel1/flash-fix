package io.turingfix.observability.metrics;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.function.DoubleSupplier;
import java.util.function.LongSupplier;
import java.util.regex.Pattern;

/**
 * Holds every metric, grouped into families (one name, one type, one help text, many label
 * sets). Registration is idempotent: asking again for the same name and labels returns the same
 * object, so components can look metrics up instead of passing them around.
 *
 * <p>Registration takes a lock and allocates; do it at startup. Updating a metric doesn't touch
 * the registry at all.
 */
public final class MetricRegistry {

  private static final Pattern NAME = Pattern.compile("[a-zA-Z_:][a-zA-Z0-9_:]*");

  /** One metric name with its type, help text and members. */
  public record Family(String name, MetricType type, String help, List<Metric> members) {}

  private final String prefix;
  private final Labels constLabels;
  private final Map<String, Family> families = new LinkedHashMap<>();
  private final Map<String, Map<Labels, Metric>> byName = new LinkedHashMap<>();

  /** No prefix, no constant labels. */
  public MetricRegistry() {
    this("", Labels.NONE);
  }

  /**
   * @param prefix prepended to every name, e.g. "turingfix_"
   * @param constLabels added to every metric, e.g. instance or engine name
   */
  public MetricRegistry(String prefix, Labels constLabels) {
    this.prefix = Objects.requireNonNull(prefix);
    this.constLabels = Objects.requireNonNull(constLabels);
  }

  public Counter counter(String name, String help, String... labels) {
    return register(name, help, MetricType.COUNTER, labels, (n, l) -> new Counter(n, l), Counter.class);
  }

  public Gauge gauge(String name, String help, String... labels) {
    return register(name, help, MetricType.GAUGE, labels, (n, l) -> new Gauge(n, l), Gauge.class);
  }

  public FunctionCounter counter(String name, String help, LongSupplier source, String... labels) {
    return register(name, help, MetricType.COUNTER, labels, (n, l) -> new FunctionCounter(n, l, source), FunctionCounter.class);
  }

  public FunctionGauge gauge(String name, String help, DoubleSupplier source, String... labels) {
    return register(name, help, MetricType.GAUGE, labels, (n, l) -> new FunctionGauge(n, l, source), FunctionGauge.class);
  }

  /** Latency histogram in nanoseconds, exported in seconds with the default 1µs-10s buckets. */
  public Histogram latency(String name, String help, String... labels) {
    return histogram(name, help, 1e-9, Histogram.LATENCY_NANOS, labels);
  }

  public Histogram histogram(String name, String help, double unitScale, long[] exportBounds, String... labels) {
    return register(
        name, help, MetricType.HISTOGRAM, labels, (n, l) -> new Histogram(n, l, unitScale, exportBounds), Histogram.class);
  }

  private interface Factory<M extends Metric> {
    M create(String name, Labels labels);
  }

  private synchronized <M extends Metric> M register(
      String name, String help, MetricType type, String[] labelPairs, Factory<M> factory, Class<M> kind) {
    String full = prefix + name;
    if (!NAME.matcher(full).matches()) {
      throw new IllegalArgumentException("bad metric name: " + full);
    }
    Labels labels = constLabels.isEmpty() ? Labels.of(labelPairs) : constLabels.and(labelPairs);
    Family family = families.get(full);
    if (family == null) {
      family = new Family(full, type, help, new ArrayList<>());
      families.put(full, family);
      byName.put(full, new LinkedHashMap<>());
    } else if (family.type() != type) {
      throw new IllegalArgumentException(full + " is already a " + family.type() + ", not a " + type);
    }
    Map<Labels, Metric> members = byName.get(full);
    Metric existing = members.get(labels);
    if (existing != null) {
      if (!kind.isInstance(existing)) {
        throw new IllegalArgumentException(full + labels + " is already registered as " + existing.getClass().getSimpleName());
      }
      return kind.cast(existing);
    }
    M metric = factory.create(full, labels);
    members.put(labels, metric);
    family.members().add(metric);
    return metric;
  }

  /** Removes one series, e.g. when a session is deleted. Returns true if it existed. */
  public synchronized boolean remove(Metric metric) {
    Map<Labels, Metric> members = byName.get(metric.name());
    if (members == null || members.remove(metric.labels()) == null) {
      return false;
    }
    families.get(metric.name()).members().remove(metric);
    return true;
  }

  /** A copy of the families, safe to iterate while others register. */
  public synchronized List<Family> families() {
    List<Family> out = new ArrayList<>(families.size());
    for (Family f : families.values()) {
      out.add(new Family(f.name(), f.type(), f.help(), Collections.unmodifiableList(new ArrayList<>(f.members()))));
    }
    return out;
  }

  /** The metric with this full name and labels, or null. */
  public synchronized Metric find(String fullName, Labels labels) {
    Map<Labels, Metric> members = byName.get(fullName);
    if (members == null) {
      return null;
    }
    Labels withConst = constLabels.isEmpty() ? labels : constLabels.and(flatten(labels));
    return members.get(withConst);
  }

  private static String[] flatten(Labels l) {
    String[] out = new String[l.size() * 2];
    for (int i = 0; i < l.size(); i++) {
      out[2 * i] = l.name(i);
      out[2 * i + 1] = l.value(i);
    }
    return out;
  }

  public String prefix() {
    return prefix;
  }
}
