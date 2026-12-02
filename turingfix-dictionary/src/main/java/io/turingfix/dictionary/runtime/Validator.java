package io.turingfix.dictionary.runtime;

import static io.turingfix.dictionary.runtime.SessionRejectReason.INCORRECT_DATA_FORMAT_FOR_VALUE;
import static io.turingfix.dictionary.runtime.SessionRejectReason.INVALID_TAG_NUMBER;
import static io.turingfix.dictionary.runtime.SessionRejectReason.REQUIRED_TAG_MISSING;
import static io.turingfix.dictionary.runtime.SessionRejectReason.TAG_NOT_DEFINED_FOR_THIS_MESSAGE_TYPE;
import static io.turingfix.dictionary.runtime.SessionRejectReason.TAG_SPECIFIED_WITHOUT_A_VALUE;
import static io.turingfix.dictionary.runtime.SessionRejectReason.VALUE_IS_INCORRECT;

import io.turingfix.core.HotPath;
import io.turingfix.core.buffer.Bytes;
import io.turingfix.dictionary.FieldDef;
import io.turingfix.dictionary.FieldType;
import io.turingfix.tagvalue.FieldIndex;

/**
 * Table-driven message validation, the same checks QuickFIX/J's DataDictionary does, mapped to
 * SessionRejectReason codes. Runs after {@link Structurer} on the same {@link MessageStructure}.
 *
 * <p>Order of checks (the first problem wins): structure (11, 13-16), then each field in wire
 * order - defined (0), belongs to this message (2), has a value (4), well-formed (6), allowed
 * value (5) - then required fields (1) for header, body, each group entry and trailer.
 */
@HotPath
public final class Validator {

  private final CompiledDictionary dictionary;
  private final ValidationSettings settings;
  private final Structurer structurer;

  public Validator(CompiledDictionary dictionary, ValidationSettings settings) {
    this.dictionary = dictionary;
    this.settings = settings;
    this.structurer = new Structurer(dictionary, settings);
  }

  public CompiledDictionary dictionary() {
    return dictionary;
  }

  /** Structures and validates in one go. {@code structure} is filled in either way. */
  public boolean validate(Bytes buf, FieldIndex fields, MessageStructure structure, ValidationResult result) {
    result.reset();
    int problem = structurer.structure(buf, fields, structure);
    if (!settings.validateIncomingMessage()) {
      return true;
    }
    if (problem >= 0) {
      result.fail(problem, structure.errorTag(), structure.errorField());
      return false;
    }
    checkFields(buf, fields, structure, result);
    if (result.ok()) {
      checkRequired(fields, structure, result);
    }
    return result.ok();
  }

  private void checkFields(Bytes buf, FieldIndex fields, MessageStructure s, ValidationResult result) {
    Scope body = s.layout().body();
    int n = fields.count();
    for (int i = 0; i < n && result.ok(); i++) {
      int tag = fields.tag(i);
      boolean userDefined = FieldDef.isUserDefinedTag(tag);
      if (userDefined && !settings.validateUserDefinedFields()) {
        continue;
      }
      FieldType type = dictionary.type(tag);
      if (type == null) {
        result.fail(INVALID_TAG_NUMBER, tag, i);
        return;
      }
      if (s.ownerOf(i) == MessageStructure.TOP
          && !s.isHeader(i)
          && !s.isTrailer(i)
          && !body.contains(tag)
          && !settings.allowUnknownMessageFields()) {
        result.fail(TAG_NOT_DEFINED_FOR_THIS_MESSAGE_TYPE, tag, i);
        return;
      }
      int offset = fields.valueOffset(i);
      int length = fields.valueLength(i);
      if (length == 0) {
        if (settings.validateFieldsHaveValues()) {
          result.fail(TAG_SPECIFIED_WITHOUT_A_VALUE, tag, i);
        }
        continue;
      }
      if (!ValueFormats.isValid(type, buf, offset, length)) {
        result.fail(INCORRECT_DATA_FORMAT_FOR_VALUE, tag, i);
        return;
      }
      if (!dictionary.isAllowedValue(tag, buf, offset, length)) {
        result.fail(VALUE_IS_INCORRECT, tag, i);
        return;
      }
    }
  }

  private void checkRequired(FieldIndex fields, MessageStructure s, ValidationResult result) {
    if (!requiredPresent(fields, s, dictionary.header(), result)
        || !requiredPresent(fields, s, s.layout().body(), result)
        || !requiredPresent(fields, s, dictionary.trailer(), result)) {
      return;
    }
    for (int g = 0; g < s.groupCount(); g++) {
      Scope scope = s.scopeOf(g);
      if (scope.requiredCount() == 0) {
        continue;
      }
      for (int e = 0; e < s.entries(g); e++) {
        for (int p = 0; p < scope.size(); p++) {
          if (scope.isRequired(p) && s.indexInEntry(fields, g, e, scope.tagAt(p)) < 0) {
            result.fail(REQUIRED_TAG_MISSING, scope.tagAt(p), -1);
            return;
          }
        }
      }
    }
  }

  private static boolean requiredPresent(FieldIndex fields, MessageStructure s, Scope scope, ValidationResult result) {
    if (scope.requiredCount() == 0) {
      return true;
    }
    for (int p = 0; p < scope.size(); p++) {
      if (scope.isRequired(p) && s.indexAtTop(fields, scope.tagAt(p)) < 0) {
        result.fail(REQUIRED_TAG_MISSING, scope.tagAt(p), -1);
        return false;
      }
    }
    return true;
  }
}
