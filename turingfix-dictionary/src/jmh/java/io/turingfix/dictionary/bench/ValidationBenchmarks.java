package io.turingfix.dictionary.bench;

import io.turingfix.core.buffer.Bytes;
import io.turingfix.dictionary.BundledDictionaries;
import io.turingfix.dictionary.Version;
import io.turingfix.dictionary.runtime.CompiledDictionary;
import io.turingfix.dictionary.runtime.MessageStructure;
import io.turingfix.dictionary.runtime.Structurer;
import io.turingfix.dictionary.runtime.ValidationResult;
import io.turingfix.dictionary.runtime.ValidationSettings;
import io.turingfix.dictionary.runtime.Validator;
import io.turingfix.tagvalue.DataFieldTags;
import io.turingfix.tagvalue.FieldIndex;
import io.turingfix.tagvalue.FixMessages;
import io.turingfix.tagvalue.SwarTokenizer;
import java.util.concurrent.TimeUnit;
import org.openjdk.jmh.annotations.Benchmark;
import org.openjdk.jmh.annotations.BenchmarkMode;
import org.openjdk.jmh.annotations.Fork;
import org.openjdk.jmh.annotations.Measurement;
import org.openjdk.jmh.annotations.Mode;
import org.openjdk.jmh.annotations.OutputTimeUnit;
import org.openjdk.jmh.annotations.Scope;
import org.openjdk.jmh.annotations.Setup;
import org.openjdk.jmh.annotations.State;
import org.openjdk.jmh.annotations.Warmup;

/**
 * Structure and validation cost for a NewOrderSingle with two parties against the FIX 4.4
 * dictionary. Target (NFR-LAT-01): tokenize + validate at most 250 ns, 0 B/op.
 */
@BenchmarkMode(Mode.AverageTime)
@OutputTimeUnit(TimeUnit.NANOSECONDS)
@Warmup(iterations = 3, time = 1)
@Measurement(iterations = 5, time = 1)
@Fork(1)
@State(Scope.Thread)
public class ValidationBenchmarks {

  private static final String ORDER =
      "35=D|49=CLIENT|56=BROKER|34=4711|52=20261201-10:00:00.123|11=ORD-1"
          + "|453=2|448=FIRM1|447=D|452=1|448=TRADER7|447=D|452=11"
          + "|21=1|55=VOD.L|54=1|60=20261201-10:00:00.120|38=100|40=2|44=72.15";

  private final FieldIndex fields = new FieldIndex(256);
  private final MessageStructure structure = new MessageStructure(256, 10_000);
  private final ValidationResult result = new ValidationResult();
  private final SwarTokenizer tokenizer = new SwarTokenizer(DataFieldTags.defaults());
  private Validator validator;
  private Structurer structurer;
  private Bytes wire;
  private int length;

  @Setup
  public void setUp() {
    CompiledDictionary fix44 = CompiledDictionary.compile(BundledDictionaries.load(Version.FIX44));
    validator = new Validator(fix44, ValidationSettings.DEFAULTS);
    structurer = new Structurer(fix44, ValidationSettings.DEFAULTS);
    String msg = FixMessages.build("FIX.4.4", ORDER);
    wire = FixMessages.direct(msg, 1024);
    length = msg.length();
    tokenizer.tokenize(wire, 0, length, fields);
  }

  @Benchmark
  public int structureOnly() {
    return structurer.structure(wire, fields, structure);
  }

  @Benchmark
  public boolean validate() {
    return validator.validate(wire, fields, structure, result);
  }

  @Benchmark
  public boolean tokenizeAndValidate() {
    tokenizer.tokenize(wire, 0, length, fields);
    return validator.validate(wire, fields, structure, result);
  }
}
