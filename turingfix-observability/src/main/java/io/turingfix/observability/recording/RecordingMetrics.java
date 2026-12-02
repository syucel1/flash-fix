package io.turingfix.observability.recording;

import io.turingfix.observability.metrics.MetricRegistry;

/** Exposes the recorder's health as metrics; dropped events are the one to alert on. */
public final class RecordingMetrics {

  private RecordingMetrics() {}

  public static void register(MetricRegistry registry, String name, EventRecorder recorder) {
    registry.counter("recorder_events_total", "Events handed to the recorder", recorder::recorded, "recorder", name);
    registry.counter("recorder_dropped_total", "Events lost because the recording ring was full", recorder::dropped, "recorder", name);
  }

  public static void register(MetricRegistry registry, RecordingWriter writer) {
    registry.counter("recording_bytes_written_total", "Bytes written to recording segments", writer::bytesWritten);
    registry.counter("recording_events_written_total", "Events written to recording segments", writer::eventsWritten);
    registry.counter("recording_segments_total", "Recording segments started", writer::segmentsCreated);
  }
}
