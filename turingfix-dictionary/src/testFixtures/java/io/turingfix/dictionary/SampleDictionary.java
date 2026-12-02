package io.turingfix.dictionary;

import static io.turingfix.dictionary.FieldType.*;

import java.util.List;

/**
 * A small FIX 4.4-shaped dictionary for tests: a real header and trailer, Heartbeat, Logon,
 * NewOrderSingle with a Parties component (a group inside a component) and an ExecutionReport
 * with a nested group. Small enough to reason about, big enough to hit every member kind.
 */
public final class SampleDictionary {

  private SampleDictionary() {}

  public static DataDictionary build() {
    return builder().build();
  }

  public static DataDictionary.Builder builder() {
    DataDictionary.Builder b = DataDictionary.builder(Version.FIX44);
    field(b, 8, "BeginString", STRING);
    field(b, 9, "BodyLength", LENGTH);
    field(b, 10, "CheckSum", STRING);
    field(b, 11, "ClOrdID", STRING);
    field(b, 14, "CumQty", QTY);
    field(b, 17, "ExecID", STRING);
    field(b, 34, "MsgSeqNum", SEQNUM);
    b.field(
        new FieldDef(
            35,
            "MsgType",
            STRING,
            List.of(
                new EnumValue("0", "HEARTBEAT"),
                new EnumValue("A", "LOGON"),
                new EnumValue("D", "ORDER_SINGLE"),
                new EnumValue("8", "EXECUTION_REPORT"))));
    field(b, 37, "OrderID", STRING);
    field(b, 38, "OrderQty", QTY);
    b.field(
        new FieldDef(
            39,
            "OrdStatus",
            CHAR,
            List.of(
                new EnumValue("0", "NEW"),
                new EnumValue("1", "PARTIALLY_FILLED"),
                new EnumValue("2", "FILLED"))));
    b.field(
        new FieldDef(
            40, "OrdType", CHAR, List.of(new EnumValue("1", "MARKET"), new EnumValue("2", "LIMIT"))));
    field(b, 43, "PossDupFlag", BOOLEAN);
    field(b, 44, "Price", PRICE);
    field(b, 49, "SenderCompID", STRING);
    field(b, 52, "SendingTime", UTCTIMESTAMP);
    b.field(
        new FieldDef(
            54, "Side", CHAR, List.of(new EnumValue("1", "BUY"), new EnumValue("2", "SELL"))));
    field(b, 55, "Symbol", STRING);
    field(b, 56, "TargetCompID", STRING);
    field(b, 58, "Text", STRING);
    field(b, 60, "TransactTime", UTCTIMESTAMP);
    field(b, 89, "Signature", DATA);
    field(b, 93, "SignatureLength", LENGTH);
    field(b, 95, "RawDataLength", LENGTH);
    field(b, 96, "RawData", DATA);
    b.field(
        new FieldDef(
            98, "EncryptMethod", INT, List.of(new EnumValue("0", "NONE_OTHER"), new EnumValue("1", "PKCS"))));
    field(b, 108, "HeartBtInt", INT);
    field(b, 112, "TestReqID", STRING);
    field(b, 141, "ResetSeqNumFlag", BOOLEAN);
    b.field(
        new FieldDef(
            150, "ExecType", CHAR, List.of(new EnumValue("0", "NEW"), new EnumValue("F", "TRADE"))));
    field(b, 151, "LeavesQty", QTY);
    b.field(
        new FieldDef(
            18,
            "ExecInst",
            MULTIPLECHARVALUE,
            List.of(new EnumValue("1", "NOT_HELD"), new EnumValue("5", "HELD"), new EnumValue("G", "AON"))));
    field(b, 447, "PartyIDSource", CHAR);
    field(b, 448, "PartyID", STRING);
    field(b, 452, "PartyRole", INT);
    field(b, 453, "NoPartyIDs", NUMINGROUP);
    field(b, 523, "PartySubID", STRING);
    field(b, 802, "NoPartySubIDs", NUMINGROUP);
    field(b, 803, "PartySubIDType", INT);

    b.header(
        List.of(
            req("BeginString"),
            req("BodyLength"),
            req("MsgType"),
            req("SenderCompID"),
            req("TargetCompID"),
            req("MsgSeqNum"),
            opt("PossDupFlag"),
            req("SendingTime")));
    b.trailer(List.of(opt("SignatureLength"), opt("Signature"), req("CheckSum")));

    b.component(
        new ComponentDef(
            "Parties",
            List.of(
                new Member.Group(
                    "NoPartyIDs",
                    false,
                    List.of(
                        opt("PartyID"),
                        opt("PartyIDSource"),
                        opt("PartyRole"),
                        new Member.Group(
                            "NoPartySubIDs", false, List.of(opt("PartySubID"), opt("PartySubIDType"))))))));

    b.message(new MessageDef("Heartbeat", "0", MessageDef.Category.ADMIN, List.of(opt("TestReqID"))));
    b.message(
        new MessageDef(
            "Logon",
            "A",
            MessageDef.Category.ADMIN,
            List.of(
                req("EncryptMethod"),
                req("HeartBtInt"),
                opt("RawDataLength"),
                opt("RawData"),
                opt("ResetSeqNumFlag"))));
    b.message(
        new MessageDef(
            "NewOrderSingle",
            "D",
            MessageDef.Category.APP,
            List.of(
                req("ClOrdID"),
                new Member.Component("Parties", false),
                opt("ExecInst"),
                req("Symbol"),
                req("Side"),
                req("TransactTime"),
                req("OrderQty"),
                req("OrdType"),
                opt("Price"),
                opt("Text"))));
    b.message(
        new MessageDef(
            "ExecutionReport",
            "8",
            MessageDef.Category.APP,
            List.of(
                req("OrderID"),
                opt("ClOrdID"),
                new Member.Component("Parties", false),
                req("ExecID"),
                req("ExecType"),
                req("OrdStatus"),
                req("Symbol"),
                req("Side"),
                req("LeavesQty"),
                req("CumQty"),
                opt("Text"))));
    return b;
  }

  public static Member.Field req(String name) {
    return new Member.Field(name, true);
  }

  public static Member.Field opt(String name) {
    return new Member.Field(name, false);
  }

  private static void field(DataDictionary.Builder b, int tag, String name, FieldType type) {
    b.field(new FieldDef(tag, name, type));
  }
}
