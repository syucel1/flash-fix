package io.turingfix.tagvalue;

/** Tag numbers the codec itself needs to know. Everything else comes from dictionaries. */
public final class Tags {

  public static final byte SOH = 0x01;
  public static final byte EQUALS = '=';

  public static final int BEGIN_STRING = 8;
  public static final int BODY_LENGTH = 9;
  public static final int CHECKSUM = 10;
  public static final int MSG_SEQ_NUM = 34;
  public static final int MSG_TYPE = 35;
  public static final int POSS_DUP_FLAG = 43;
  public static final int SENDER_COMP_ID = 49;
  public static final int SENDING_TIME = 52;
  public static final int TARGET_COMP_ID = 56;
  public static final int SIGNATURE = 89;
  public static final int SIGNATURE_LENGTH = 93;
  public static final int POSS_RESEND = 97;
  public static final int ORIG_SENDING_TIME = 122;
  public static final int APPL_VER_ID = 1128;

  private Tags() {}
}
