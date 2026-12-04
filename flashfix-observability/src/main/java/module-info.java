/**
 * Observability for FlashFix: zero-GC metrics with a Prometheus endpoint, a binary event
 * recorder, and Elastic Common Schema JSON logs for Filebeat / Elasticsearch / Kibana.
 */
module io.flashfix.observability {
  requires transitive io.flashfix.core;
  requires transitive io.flashfix.tagvalue;
  requires transitive io.flashfix.dictionary;
  requires java.management;
  requires jdk.httpserver;

  exports io.flashfix.observability;
  exports io.flashfix.observability.codec;
  exports io.flashfix.observability.demo;
  exports io.flashfix.observability.logging;
  exports io.flashfix.observability.metrics;
  exports io.flashfix.observability.prometheus;
  exports io.flashfix.observability.recording;
}
