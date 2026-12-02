package io.turingfix.dictionary;

import java.util.Locale;

/**
 * FIX data types, as spelled in QuickFIX XML and FIX Orchestra. A few old aliases (TIME, DATE,
 * UTCDATE) from FIX 4.0-4.2 are kept as their own constants so a dictionary round-trips
 * unchanged; {@link #canonical()} maps them to the modern type.
 */
public enum FieldType {
  // integers
  INT(Kind.INTEGER),
  LENGTH(Kind.INTEGER),
  NUMINGROUP(Kind.INTEGER),
  SEQNUM(Kind.INTEGER),
  TAGNUM(Kind.INTEGER),
  DAYOFMONTH(Kind.INTEGER),
  // decimals
  FLOAT(Kind.DECIMAL),
  QTY(Kind.DECIMAL),
  PRICE(Kind.DECIMAL),
  PRICEOFFSET(Kind.DECIMAL),
  AMT(Kind.DECIMAL),
  PERCENTAGE(Kind.DECIMAL),
  // single characters
  CHAR(Kind.CHAR),
  BOOLEAN(Kind.BOOLEAN),
  // text
  STRING(Kind.TEXT),
  MULTIPLECHARVALUE(Kind.TEXT),
  MULTIPLESTRINGVALUE(Kind.TEXT),
  MULTIPLEVALUESTRING(Kind.TEXT),
  COUNTRY(Kind.TEXT),
  CURRENCY(Kind.TEXT),
  EXCHANGE(Kind.TEXT),
  LANGUAGE(Kind.TEXT),
  XID(Kind.TEXT),
  XIDREF(Kind.TEXT),
  MONTHYEAR(Kind.TEXT),
  LOCALMKTDATE(Kind.TEXT),
  LOCALMKTTIME(Kind.TEXT),
  TZTIMEONLY(Kind.TEXT),
  TZTIMESTAMP(Kind.TEXT),
  TENOR(Kind.TEXT),
  PATTERN(Kind.TEXT),
  RESERVED100PLUS(Kind.INTEGER),
  RESERVED1000PLUS(Kind.INTEGER),
  RESERVED4000PLUS(Kind.INTEGER),
  // time
  UTCTIMESTAMP(Kind.TIMESTAMP),
  UTCTIMEONLY(Kind.TEXT),
  UTCDATEONLY(Kind.TEXT),
  // binary
  DATA(Kind.DATA),
  XMLDATA(Kind.DATA),
  // FIX 4.0 - 4.2 spellings
  TIME(Kind.TIMESTAMP),
  DATE(Kind.TEXT),
  UTCDATE(Kind.TEXT);

  /** How the codec treats a value; enough for code generation and validation. */
  public enum Kind {
    INTEGER,
    DECIMAL,
    CHAR,
    BOOLEAN,
    TEXT,
    TIMESTAMP,
    DATA
  }

  private final Kind kind;

  FieldType(Kind kind) {
    this.kind = kind;
  }

  public Kind kind() {
    return kind;
  }

  /** The type a FIX 4.0-4.2 alias stands for; every other type maps to itself. */
  public FieldType canonical() {
    return switch (this) {
      case TIME -> UTCTIMESTAMP;
      case DATE -> LOCALMKTDATE;
      case UTCDATE -> UTCDATEONLY;
      default -> this;
    };
  }

  /** Space-separated lists of values; enums apply to each element, not the whole value. */
  public boolean isMultiValue() {
    return this == MULTIPLECHARVALUE || this == MULTIPLESTRINGVALUE || this == MULTIPLEVALUESTRING;
  }

  public boolean isData() {
    return kind == Kind.DATA;
  }

  /**
   * Parses a type name. Case-insensitive, and accepts the Orchestra spellings ("Int", "Qty",
   * "UTCTimestamp", "MultipleCharValue"...). Unknown names give {@code null}.
   */
  public static FieldType parse(String name) {
    String n = name.trim().toUpperCase(Locale.ROOT);
    return switch (n) {
      case "NUMINGROUP", "NUMINGRP" -> NUMINGROUP;
      case "LOCALMKTDATE", "LOCALMARKETDATE" -> LOCALMKTDATE;
      case "LOCALMKTTIME", "LOCALMARKETTIME" -> LOCALMKTTIME;
      default -> {
        for (FieldType t : values()) {
          if (t.name().equals(n)) {
            yield t;
          }
        }
        yield null;
      }
    };
  }
}
