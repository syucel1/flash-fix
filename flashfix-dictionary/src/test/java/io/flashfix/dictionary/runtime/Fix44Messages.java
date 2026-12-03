package io.flashfix.dictionary.runtime;

import io.flashfix.core.buffer.Bytes;
import io.flashfix.dictionary.BundledDictionaries;
import io.flashfix.dictionary.Version;
import io.flashfix.tagvalue.DataFieldTags;
import io.flashfix.tagvalue.FieldIndex;
import io.flashfix.tagvalue.FixMessages;
import io.flashfix.tagvalue.SwarTokenizer;

/** Tokenizes readable FIX 4.4 test messages and runs them through the validator. */
final class Fix44Messages {

  static final CompiledDictionary FIX44 = CompiledDictionary.compile(BundledDictionaries.load(Version.FIX44));

  static final String HEADER = "35=D|49=A|56=B|34=2|52=20261201-10:00:00.000|";
  static final String ORDER_BODY = "11=O1|21=1|55=VOD.L|54=1|60=20261201-10:00:00.000|38=100|40=2|44=10.5";
  static final String ORDER = HEADER + ORDER_BODY;

  final FieldIndex fields = new FieldIndex(256);
  final MessageStructure structure = new MessageStructure(256, 40_000);
  final ValidationResult result = new ValidationResult();
  Bytes buffer;

  void tokenize(String body) {
    String wire = FixMessages.build("FIX.4.4", body);
    buffer = FixMessages.bytes(wire);
    int n = new SwarTokenizer(DataFieldTags.defaults()).tokenize(buffer, 0, wire.length(), fields);
    if (n < 0) {
      throw new IllegalArgumentException("does not tokenize: " + body);
    }
  }

  ValidationResult validate(ValidationSettings settings, String body) {
    tokenize(body);
    new Validator(FIX44, settings).validate(buffer, fields, structure, result);
    return result;
  }

  int structure(String body) {
    tokenize(body);
    return new Structurer(FIX44, ValidationSettings.DEFAULTS).structure(buffer, fields, structure);
  }
}
