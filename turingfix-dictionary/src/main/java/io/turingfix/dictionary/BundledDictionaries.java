package io.turingfix.dictionary;

import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * The QuickFIX dictionaries shipped inside this module, loaded on first use and cached.
 *
 * <pre>{@code DataDictionary fix44 = BundledDictionaries.load(Version.FIX44);}</pre>
 */
public final class BundledDictionaries {

  /** Every bundled version, oldest first; FIXT 1.1 last. */
  public static final List<Version> VERSIONS =
      List.of(
          Version.FIX40,
          Version.FIX41,
          Version.FIX42,
          Version.FIX43,
          Version.FIX44,
          Version.FIX50,
          Version.FIX50SP1,
          Version.FIX50SP2,
          Version.FIXT11);

  private static final Map<Version, DataDictionary> CACHE = new ConcurrentHashMap<>();

  private BundledDictionaries() {}

  public static DataDictionary load(Version version) {
    return CACHE.computeIfAbsent(version, BundledDictionaries::read);
  }

  /** Resource path of a bundled file, e.g. {@code spec/FIX44.xml}, relative to this class. */
  public static String resourceName(Version version) {
    return "spec/" + version.id() + ".xml";
  }

  private static DataDictionary read(Version version) {
    if (!VERSIONS.contains(version)) {
      throw new IllegalArgumentException("no bundled dictionary for " + version);
    }
    String name = resourceName(version);
    try (InputStream in = BundledDictionaries.class.getResourceAsStream(name)) {
      if (in == null) {
        throw new IllegalStateException("missing resource " + name);
      }
      return QuickFixXmlLoader.load(in, name);
    } catch (IOException e) {
      throw new UncheckedIOException(e);
    }
  }
}
