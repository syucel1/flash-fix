package io.turingfix.dictionary;

import java.io.IOException;
import java.io.OutputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Locale;

/**
 * Command-line helper for dictionaries.
 *
 * <pre>
 * DictionaryTool check   FIX44.xml                  consistency check, prints problems
 * DictionaryTool convert FIX44.xml FIX44.tfxd       QuickFIX XML / Orchestra / .tfxd, by extension
 * DictionaryTool convert FIX44.xml FIX44.orchestra.xml
 * DictionaryTool diff    a.xml b.xml                differences, one per line
 * DictionaryTool merge   FIX44.xml venue.xml out.tfxd   apply a dialect overlay
 * </pre>
 *
 * Inputs can also be a bundled version name (FIX44, FIX50SP2, ...). A file whose root element is
 * an Orchestra {@code repository} is read as Orchestra.
 */
public final class DictionaryTool {

  private DictionaryTool() {}

  public static void main(String[] args) throws IOException {
    if (args.length < 2) {
      usage();
      return;
    }
    switch (args[0]) {
      case "check" -> {
        List<DictionaryCheck.Problem> problems = DictionaryCheck.check(load(args[1]));
        problems.forEach(System.out::println);
        System.out.println(problems.size() + " problem(s)");
        if (problems.stream().anyMatch(p -> p.severity() == DictionaryCheck.Severity.ERROR)) {
          System.exit(1);
        }
      }
      case "convert" -> {
        need(args, 3);
        DataDictionary d = load(args[1]);
        save(d, Path.of(args[2]));
        System.out.println("wrote " + d + " to " + args[2]);
      }
      case "diff" -> {
        need(args, 3);
        List<String> diff = DictionaryDiff.compare(load(args[1]), load(args[2]));
        diff.forEach(System.out::println);
        System.exit(diff.isEmpty() ? 0 : 1);
      }
      case "merge" -> {
        need(args, 4);
        DataDictionary merged = DialectMerger.mergeAndCheck(load(args[1]), load(args[2]));
        save(merged, Path.of(args[3]));
        System.out.println("wrote " + merged + " to " + args[3]);
      }
      default -> usage();
    }
  }

  /** A bundled version name, a .tfxd file, an Orchestra repository or QuickFIX XML. */
  public static DataDictionary load(String nameOrPath) throws IOException {
    for (Version v : BundledDictionaries.VERSIONS) {
      if (v.id().equalsIgnoreCase(nameOrPath)) {
        return BundledDictionaries.load(v);
      }
    }
    Path p = Path.of(nameOrPath);
    if (p.toString().toLowerCase(Locale.ROOT).endsWith(".tfxd")) {
      return Tfxd.read(p);
    }
    if (isOrchestra(p)) {
      return OrchestraLoader.load(p);
    }
    return QuickFixXmlLoader.load(p);
  }

  static void save(DataDictionary d, Path p) throws IOException {
    String name = p.getFileName().toString().toLowerCase(Locale.ROOT);
    if (name.endsWith(".tfxd")) {
      Tfxd.write(d, p);
    } else if (name.endsWith(".xml")) {
      try (OutputStream out = Files.newOutputStream(p)) {
        OrchestraWriter.write(d, out);
      }
    } else {
      throw new IllegalArgumentException("output must end in .tfxd or .xml: " + p);
    }
  }

  private static boolean isOrchestra(Path p) throws IOException {
    byte[] head = new byte[2048];
    int n;
    try (var in = Files.newInputStream(p)) {
      n = in.readNBytes(head, 0, head.length);
    }
    String start = new String(head, 0, n, java.nio.charset.StandardCharsets.UTF_8);
    return start.contains(":repository") || start.contains("<repository");
  }

  private static void need(String[] args, int n) {
    if (args.length < n) {
      usage();
      System.exit(2);
    }
  }

  private static void usage() {
    System.err.println(
        """
        usage:
          DictionaryTool check   <dictionary>
          DictionaryTool convert <dictionary> <out.tfxd|out.xml>
          DictionaryTool diff    <dictionary> <dictionary>
          DictionaryTool merge   <base> <overlay> <out.tfxd|out.xml>""");
  }
}
