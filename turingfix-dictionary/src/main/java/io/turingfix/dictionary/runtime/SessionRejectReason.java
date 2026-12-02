package io.turingfix.dictionary.runtime;

/** SessionRejectReason(373) values, as used in a Reject(3). */
public final class SessionRejectReason {

  public static final int INVALID_TAG_NUMBER = 0;
  public static final int REQUIRED_TAG_MISSING = 1;
  public static final int TAG_NOT_DEFINED_FOR_THIS_MESSAGE_TYPE = 2;
  public static final int UNDEFINED_TAG = 3;
  public static final int TAG_SPECIFIED_WITHOUT_A_VALUE = 4;
  public static final int VALUE_IS_INCORRECT = 5;
  public static final int INCORRECT_DATA_FORMAT_FOR_VALUE = 6;
  public static final int DECRYPTION_PROBLEM = 7;
  public static final int SIGNATURE_PROBLEM = 8;
  public static final int COMPID_PROBLEM = 9;
  public static final int SENDINGTIME_ACCURACY_PROBLEM = 10;
  public static final int INVALID_MSGTYPE = 11;
  public static final int XML_VALIDATION_ERROR = 12;
  public static final int TAG_APPEARS_MORE_THAN_ONCE = 13;
  public static final int TAG_SPECIFIED_OUT_OF_REQUIRED_ORDER = 14;
  public static final int REPEATING_GROUP_FIELDS_OUT_OF_ORDER = 15;
  public static final int INCORRECT_NUMINGROUP_COUNT_FOR_REPEATING_GROUP = 16;
  public static final int NON_DATA_VALUE_INCLUDES_FIELD_DELIMITER = 17;
  public static final int INVALID_UNSUPPORTED_APPLICATION_VERSION = 18;
  public static final int OTHER = 99;

  /** Text for Reject Text(58), the same wording QuickFIX uses. */
  private static final String[] TEXT = {
    "Invalid tag number",
    "Required tag missing",
    "Tag not defined for this message type",
    "Undefined tag",
    "Tag specified without a value",
    "Value is incorrect (out of range) for this tag",
    "Incorrect data format for value",
    "Decryption problem",
    "Signature problem",
    "CompID problem",
    "SendingTime accuracy problem",
    "Invalid MsgType",
    "XML validation error",
    "Tag appears more than once",
    "Tag specified out of required order",
    "Repeating group fields out of order",
    "Incorrect NumInGroup count for repeating group",
    "Non-data value includes field delimiter",
    "Invalid or unsupported application version",
  };

  private SessionRejectReason() {}

  public static String text(int reason) {
    return reason >= 0 && reason < TEXT.length ? TEXT[reason] : "Other";
  }
}
