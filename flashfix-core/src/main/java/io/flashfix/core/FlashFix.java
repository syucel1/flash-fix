package io.flashfix.core;

/** Build information. */
public final class FlashFix {
  private FlashFix() {}

  /** Version string from the jar manifest, or {@code "dev"} when running from classes. */
  public static String version() {
    String v = FlashFix.class.getPackage().getImplementationVersion();
    return v == null ? "dev" : v;
  }
}
