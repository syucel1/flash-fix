package io.turingfix.core;

/** Build information. */
public final class TuringFix {
  private TuringFix() {}

  /** Version string from the jar manifest, or {@code "dev"} when running from classes. */
  public static String version() {
    String v = TuringFix.class.getPackage().getImplementationVersion();
    return v == null ? "dev" : v;
  }
}
