package io.turingfix.dictionary.runtime;

import java.util.Locale;
import java.util.Map;

/**
 * What the validator checks. Defaults and setting names match QuickFIX/J, so an existing session
 * config carries over:
 *
 * <table>
 *   <tr><th>QuickFIX/J setting</th><th>default</th></tr>
 *   <tr><td>ValidateIncomingMessage</td><td>Y</td></tr>
 *   <tr><td>ValidateFieldsOutOfOrder</td><td>Y</td></tr>
 *   <tr><td>ValidateFieldsHaveValues</td><td>Y</td></tr>
 *   <tr><td>ValidateUserDefinedFields</td><td>Y</td></tr>
 *   <tr><td>AllowUnknownMsgFields</td><td>N</td></tr>
 *   <tr><td>ValidateUnorderedGroupFields</td><td>Y</td></tr>
 *   <tr><td>FirstFieldInGroupIsDelimiter</td><td>N</td></tr>
 * </table>
 */
public record ValidationSettings(
    boolean validateIncomingMessage,
    boolean validateFieldsOutOfOrder,
    boolean validateFieldsHaveValues,
    boolean validateUserDefinedFields,
    boolean allowUnknownMessageFields,
    boolean validateUnorderedGroupFields,
    boolean firstFieldInGroupIsDelimiter) {

  public static final ValidationSettings DEFAULTS =
      new ValidationSettings(true, true, true, true, false, true, false);

  /** Structure only: groups are still split up, but nothing is rejected. */
  public static final ValidationSettings OFF =
      new ValidationSettings(false, false, false, false, true, false, false);

  /**
   * Reads the QuickFIX/J setting names from a session's settings; missing keys keep their
   * default. Values are Y/N (case-insensitive; "true"/"false" work too).
   */
  public static ValidationSettings fromSettings(Map<String, String> settings) {
    return new ValidationSettings(
        flag(settings, "ValidateIncomingMessage", DEFAULTS.validateIncomingMessage),
        flag(settings, "ValidateFieldsOutOfOrder", DEFAULTS.validateFieldsOutOfOrder),
        flag(settings, "ValidateFieldsHaveValues", DEFAULTS.validateFieldsHaveValues),
        flag(settings, "ValidateUserDefinedFields", DEFAULTS.validateUserDefinedFields),
        flag(settings, "AllowUnknownMsgFields", DEFAULTS.allowUnknownMessageFields),
        flag(settings, "ValidateUnorderedGroupFields", DEFAULTS.validateUnorderedGroupFields),
        flag(settings, "FirstFieldInGroupIsDelimiter", DEFAULTS.firstFieldInGroupIsDelimiter));
  }

  private static boolean flag(Map<String, String> settings, String key, boolean defaultValue) {
    String v = settings.get(key);
    if (v == null) {
      return defaultValue;
    }
    return switch (v.trim().toUpperCase(Locale.ROOT)) {
      case "Y", "YES", "TRUE" -> true;
      case "N", "NO", "FALSE" -> false;
      default -> throw new IllegalArgumentException(key + " must be Y or N, not " + v);
    };
  }
}
