package io.turingfix.messages.fix44;

import static org.assertj.core.api.Assertions.assertThat;

import io.turingfix.core.buffer.Bytes;
import io.turingfix.core.number.Decimal;
import io.turingfix.dictionary.BundledDictionaries;
import io.turingfix.dictionary.Version;
import io.turingfix.dictionary.runtime.CompiledDictionary;
import io.turingfix.dictionary.runtime.MessageStructure;
import io.turingfix.dictionary.runtime.ValidationResult;
import io.turingfix.dictionary.runtime.ValidationSettings;
import io.turingfix.dictionary.runtime.Validator;
import io.turingfix.tagvalue.DataFieldTags;
import io.turingfix.tagvalue.FieldIndex;
import io.turingfix.tagvalue.FixMessages;
import io.turingfix.tagvalue.SwarTokenizer;
import io.turingfix.testkit.AllocationGuard;
import java.time.Instant;
import org.junit.jupiter.api.Test;

/** Encode with the generated encoders, decode with the generated decoders, check they agree. */
class GeneratedCodecTest {

  private static final CompiledDictionary FIX44 = CompiledDictionary.compile(BundledDictionaries.load(Version.FIX44));
  private static final long T0 = Instant.parse("2026-12-01T10:00:00.250Z").toEpochMilli() * 1_000_000L;

  private final Bytes buffer = Bytes.allocateDirect(4096);
  private final FieldIndex fields = new FieldIndex(256);
  private final MessageStructure structure = new MessageStructure(256, 10_000);
  private final ValidationResult result = new ValidationResult();
  private final Validator validator = new Validator(FIX44, ValidationSettings.DEFAULTS);
  private final SwarTokenizer tokenizer = new SwarTokenizer(DataFieldTags.defaults());
  private final Fix44Dispatcher dispatcher = new Fix44Dispatcher();

  private final NewOrderSingleEncoder order = new NewOrderSingleEncoder();

  private int encodeOrder(int seqNum) {
    order.begin(buffer, 0)
        .senderCompID("CLIENT")
        .targetCompID("BROKER")
        .msgSeqNum(seqNum)
        .sendingTime(T0)
        .clOrdID("ORD-" + seqNum)
        .noPartyIDs(2)
            .partyID("FIRM1").partyIDSource('D').partyRole(1)
            .noPartySubIDs(1).partySubID("DESK").partySubIDType(9).end()
            .partyID("TRADER7").partyIDSource('D').partyRole(11)
            .end()
        .handlInst(Fix44Values.HandlInst.AUTOMATED_EXECUTION_NO_INTERVENTION)
        .symbol("VOD.L")
        .side(Fix44Values.Side.BUY)
        .transactTime(T0)
        .orderQty(new Decimal(250, 0))
        .ordType(Fix44Values.OrdType.LIMIT)
        .price(new Decimal(7215, 2));
    return order.finish();
  }

  private void parse(int length) {
    int off = order.messageOffset();
    assertThat(tokenizer.tokenize(buffer, off, length, fields)).isPositive();
    validator.validate(buffer, fields, structure, result);
  }

  @Test
  void encodedOrderValidatesAndDecodes() {
    parse(encodeOrder(42));
    assertThat(result.ok()).as(result.describe()).isTrue();

    NewOrderSingleDecoder[] seen = new NewOrderSingleDecoder[1];
    boolean known =
        dispatcher.dispatch(
            buffer,
            fields,
            structure,
            new Fix44Handler() {
              @Override
              public void onNewOrderSingle(NewOrderSingleDecoder m) {
                seen[0] = m;
                assertThat(m.msgSeqNum()).isEqualTo(42);
                assertThat(m.senderCompID().toString()).isEqualTo("CLIENT");
                assertThat(m.sendingTimeNanos()).isEqualTo(T0);
                assertThat(m.clOrdID().toString()).isEqualTo("ORD-42");
                assertThat(m.side()).isEqualTo((byte) Fix44Values.Side.BUY);
                assertThat(m.ordType()).isEqualTo((byte) Fix44Values.OrdType.LIMIT);
                Decimal px = new Decimal();
                assertThat(m.price(px)).isTrue();
                assertThat(px).isEqualTo(new Decimal(7215, 2));
                assertThat(m.transactTimeNanos()).isEqualTo(T0);
                assertThat(m.hasStopPx()).isFalse();

                NoPartyIDsDecoder parties = m.noPartyIDs();
                assertThat(parties.count()).isEqualTo(2);
                assertThat(parties.next()).isTrue();
                assertThat(parties.partyID().toString()).isEqualTo("FIRM1");
                assertThat(parties.partyRole()).isEqualTo(1);
                assertThat(parties.noPartySubIDs().count()).isEqualTo(1);
                assertThat(parties.noPartySubIDs().next()).isTrue();
                assertThat(parties.noPartySubIDs().partySubID().toString()).isEqualTo("DESK");
                assertThat(parties.next()).isTrue();
                assertThat(parties.partyID().toString()).isEqualTo("TRADER7");
                assertThat(parties.noPartySubIDs().count()).isZero();
                assertThat(parties.next()).isFalse();
              }
            });
    assertThat(known).isTrue();
    assertThat(seen[0]).isNotNull();
  }

  @Test
  void unknownMsgTypeGoesToOther() {
    String wire = FixMessages.build("FIX.4.4", "35=ZZ|49=A|56=B|34=1|52=20261201-10:00:00");
    Bytes b = FixMessages.bytes(wire);
    tokenizer.tokenize(b, 0, wire.length(), fields);
    validator.validate(b, fields, structure, result);
    int[] other = {0};
    boolean known =
        dispatcher.dispatch(
            b,
            fields,
            structure,
            new Fix44Handler() {
              @Override
              public void onOther(Bytes buf, FieldIndex f, MessageStructure s) {
                other[0]++;
              }
            });
    assertThat(known).isFalse();
    assertThat(other[0]).isEqualTo(1);
  }

  @Test
  void defaultHandlerMethodsFallBackToOther() {
    LogonEncoder logon = new LogonEncoder();
    int len =
        logon.begin(buffer, 0)
            .senderCompID("A")
            .targetCompID("B")
            .msgSeqNum(1)
            .sendingTime(T0)
            .encryptMethod(0)
            .heartBtInt(30)
            .resetSeqNumFlag(true)
            .finish();
    tokenizer.tokenize(buffer, logon.messageOffset(), len, fields);
    assertThat(validator.validate(buffer, fields, structure, result)).as(result.describe()).isTrue();
    int[] other = {0};
    dispatcher.dispatch(
        buffer,
        fields,
        structure,
        new Fix44Handler() {
          @Override
          public void onOther(Bytes buf, FieldIndex f, MessageStructure s) {
            other[0]++;
            assertThat(s.layout().name()).isEqualTo("Logon");
          }
        });
    assertThat(other[0]).isEqualTo(1);
  }

  @Test
  void tagsAndValues() {
    assertThat(Fix44Tags.CL_ORD_ID).isEqualTo(11);
    assertThat(Fix44Tags.NO_PARTY_IDS).isEqualTo(453);
    assertThat(Fix44Tags.MD_ENTRY_PX).isEqualTo(270);
    assertThat(Fix44Values.Side.SELL).isEqualTo('2');
    assertThat(Fix44Values.EncryptMethod.NONE).isZero();
    assertThat(NewOrderSingleDecoder.MSG_TYPE).isEqualTo("D");
    assertThat(Fix44Encoder.BEGIN_STRING).isEqualTo("FIX.4.4");
  }

  @Test
  void decodingThroughTheDispatcherDoesNotAllocate() {
    int len = encodeOrder(7);
    int off = order.messageOffset();
    long[] sink = {0};
    Decimal px = new Decimal();
    Fix44Handler handler =
        new Fix44Handler() {
          @Override
          public void onNewOrderSingle(NewOrderSingleDecoder m) {
            NoPartyIDsDecoder parties = m.noPartyIDs();
            while (parties.next()) {
              sink[0] += parties.partyRole();
            }
            m.price(px);
            sink[0] += m.msgSeqNum() + m.side() + px.mantissa() + m.clOrdID().length();
          }
        };
    AllocationGuard.assertNoAllocation(
        () -> {
          tokenizer.tokenize(buffer, off, len, fields);
          validator.validate(buffer, fields, structure, result);
          dispatcher.dispatch(buffer, fields, structure, handler);
        });
    assertThat(sink[0]).isPositive();
  }
}
