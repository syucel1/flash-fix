package io.turingfix.dictionary.runtime;

import io.turingfix.core.HotPath;
import io.turingfix.core.buffer.Bytes;
import io.turingfix.core.time.UtcTimestamps;
import io.turingfix.dictionary.FieldType;

/** Wire-format checks per FIX data type. Lenient where QuickFIX/J is lenient. */
@HotPath
final class ValueFormats {

  private ValueFormats() {}

  static boolean isValid(FieldType type, Bytes b, int offset, int length) {
    return switch (type.canonical()) {
      case INT, LENGTH, NUMINGROUP, SEQNUM, TAGNUM, DAYOFMONTH -> isInteger(b, offset, length);
      case RESERVED100PLUS, RESERVED1000PLUS, RESERVED4000PLUS -> isInteger(b, offset, length);
      case FLOAT, QTY, PRICE, PRICEOFFSET, AMT, PERCENTAGE -> isDecimal(b, offset, length);
      case CHAR -> length == 1;
      case BOOLEAN -> length == 1 && (b.getByte(offset) == 'Y' || b.getByte(offset) == 'N');
      case UTCTIMESTAMP -> UtcTimestamps.parse(b, offset, length) != UtcTimestamps.INVALID;
      case LOCALMKTDATE, UTCDATEONLY -> length == 8 && allDigits(b, offset, 8);
      case MONTHYEAR -> isMonthYear(b, offset, length);
      case UTCTIMEONLY -> isTimeOnly(b, offset, length);
      default -> true; // strings, data and the rest: anything goes
    };
  }

  static boolean isInteger(Bytes b, int offset, int length) {
    int i = offset;
    int end = offset + length;
    if (i < end && b.getByte(i) == '-') {
      i++;
    }
    return i < end && allDigits(b, i, end - i);
  }

  static boolean isDecimal(Bytes b, int offset, int length) {
    int i = offset;
    int end = offset + length;
    if (i < end && b.getByte(i) == '-') {
      i++;
    }
    int digits = 0;
    boolean dot = false;
    for (; i < end; i++) {
      byte c = b.getByte(i);
      if (c >= '0' && c <= '9') {
        digits++;
      } else if (c == '.' && !dot) {
        dot = true;
      } else {
        return false;
      }
    }
    return digits > 0;
  }

  // YYYYMM, YYYYMMDD or YYYYMMwN
  private static boolean isMonthYear(Bytes b, int offset, int length) {
    if (length == 6 || length == 8 && allDigits(b, offset, 8)) {
      return allDigits(b, offset, 6);
    }
    return length == 8 && allDigits(b, offset, 6) && b.getByte(offset + 6) == 'w' && isDigit(b.getByte(offset + 7));
  }

  // HH:MM:SS with optional .sss[sss[sss]]
  private static boolean isTimeOnly(Bytes b, int offset, int length) {
    if (length < 8 || b.getByte(offset + 2) != ':' || b.getByte(offset + 5) != ':') {
      return false;
    }
    if (!allDigits(b, offset, 2) || !allDigits(b, offset + 3, 2) || !allDigits(b, offset + 6, 2)) {
      return false;
    }
    if (length == 8) {
      return true;
    }
    return b.getByte(offset + 8) == '.' && length > 9 && allDigits(b, offset + 9, length - 9);
  }

  static boolean allDigits(Bytes b, int offset, int length) {
    for (int i = offset; i < offset + length; i++) {
      if (!isDigit(b.getByte(i))) {
        return false;
      }
    }
    return true;
  }

  private static boolean isDigit(byte c) {
    return c >= '0' && c <= '9';
  }
}
