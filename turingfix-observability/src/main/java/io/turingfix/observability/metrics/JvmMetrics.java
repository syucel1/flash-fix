package io.turingfix.observability.metrics;

import java.lang.management.BufferPoolMXBean;
import java.lang.management.GarbageCollectorMXBean;
import java.lang.management.ManagementFactory;
import java.lang.management.MemoryMXBean;
import java.lang.management.ThreadMXBean;

/**
 * JVM metrics read on each scrape. The interesting one for a zero-GC engine is
 * {@code jvm_gc_collections_total}: after warm-up it should stay flat, and the shipped Grafana
 * dashboard and alert rules watch exactly that.
 */
public final class JvmMetrics {

  private JvmMetrics() {}

  public static void register(MetricRegistry registry) {
    for (GarbageCollectorMXBean gc : ManagementFactory.getGarbageCollectorMXBeans()) {
      String name = gc.getName();
      registry.counter("jvm_gc_collections_total", "GC runs by collector", () -> Math.max(0, gc.getCollectionCount()), "gc", name);
      registry.gauge("jvm_gc_collection_seconds", "Total time spent in GC by collector", () -> Math.max(0, gc.getCollectionTime()) / 1000.0, "gc", name);
    }
    MemoryMXBean memory = ManagementFactory.getMemoryMXBean();
    registry.gauge("jvm_memory_used_bytes", "Memory in use", () -> memory.getHeapMemoryUsage().getUsed(), "area", "heap");
    registry.gauge("jvm_memory_used_bytes", "Memory in use", () -> memory.getNonHeapMemoryUsage().getUsed(), "area", "nonheap");
    registry.gauge("jvm_memory_max_bytes", "Maximum memory", () -> memory.getHeapMemoryUsage().getMax(), "area", "heap");
    for (BufferPoolMXBean pool : ManagementFactory.getPlatformMXBeans(BufferPoolMXBean.class)) {
      registry.gauge("jvm_buffer_pool_used_bytes", "Off-heap buffer pool usage", pool::getMemoryUsed, "pool", pool.getName());
    }
    ThreadMXBean threads = ManagementFactory.getThreadMXBean();
    registry.gauge("jvm_threads_live", "Live threads", threads::getThreadCount);
    long start = ManagementFactory.getRuntimeMXBean().getStartTime();
    registry.gauge("process_start_time_seconds", "Process start, epoch seconds", () -> start / 1000.0);
    registry.gauge("process_uptime_seconds", "Seconds since the JVM started", () -> ManagementFactory.getRuntimeMXBean().getUptime() / 1000.0);
    Runtime rt = Runtime.getRuntime();
    registry.gauge("process_available_processors", "CPUs available to the JVM", rt::availableProcessors);
  }
}
