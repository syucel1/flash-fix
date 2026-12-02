/**
 * Observability for TuringFix: zero-GC metrics with a Prometheus endpoint, a binary event
 * recorder, and Elastic Common Schema JSON logs for Filebeat / Elasticsearch / Kibana.
 */
module io.turingfix.observability {
  requires transitive io.turingfix.core;
  requires transitive io.turingfix.tagvalue;
  requires transitive io.turingfix.dictionary;
  requires java.management;
  requires jdk.httpserver;

  exports io.turingfix.observability;
  exports io.turingfix.observability.codec;
  exports io.turingfix.observability.demo;
  exports io.turingfix.observability.logging;
  exports io.turingfix.observability.metrics;
  exports io.turingfix.observability.prometheus;
  exports io.turingfix.observability.recording;
}
