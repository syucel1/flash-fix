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
import io.turingfix.tagvalue.SwarTokenizer;
import java.nio.charset.StandardCharsets;
import java.util.List;
import net.jqwik.api.Arbitraries;
import net.jqwik.api.Arbitrary;
import net.jqwik.api.Combinators;
import net.jqwik.api.ForAll;
import net.jqwik.api.Property;
import net.jqwik.api.Provide;

/**
 * Random ExecutionReports, encoded with the generated encoder, then read back two ways: through
 * the generated decoder and through plain runtime lookups on the structure. Both must agree with
 * each other and with what was written.
 */
class GeneratedVsRuntimeTest {

  private static final CompiledDictionary FIX44 = CompiledDictionary.compile(BundledDictionaries.load(Version.FIX44));

  record Party(String id, int role) {}

  record Report(int seqNum, String orderId, String execId, char side, long qtyUnits, List<Party> parties) {}

  @Provide
  Arbitrary<Report> reports() {
    Arbitrary<String> ids = Arbitraries.strings().withChars("ABCDEFGHJK0123456789-").ofMinLength(1).ofMaxLength(20);
    Arbitrary<Party> party = Combinators.combine(ids, Arbitraries.integers().between(1, 99)).as(Party::new);
    return Combinators.combine(
            Arbitraries.integers().between(1, 9_999_999),
            ids,
            ids,
            Arbitraries.of('1', '2', '5'),
            Arbitraries.longs().between(1, 10_000_000),
            party.list().ofMaxSize(5))
        .as(Report::new);
  }

  @Property(tries = 300)
  void generatedDecoderAgreesWithRuntimeLookups(@ForAll("reports") Report r) {
    Bytes buffer = Bytes.allocate(4096);
    ExecutionReportEncoder enc = new ExecutionReportEncoder();
    enc.begin(buffer, 0)
        .senderCompID("BROKER")
        .targetCompID("CLIENT")
        .msgSeqNum(r.seqNum())
        .sendingTime(1_796_119_200_000_000_000L)
        .orderID(r.orderId());
    if (!r.parties().isEmpty()) {
      NoPartyIDsEncoder<ExecutionReportEncoder> parties = enc.noPartyIDs(r.parties().size());
      for (Party p : r.parties()) {
        parties.partyID(p.id()).partyIDSource('D').partyRole(p.role());
      }
      parties.end();
    }
    int len =
        enc.execID(r.execId())
            .execType(Fix44Values.ExecType.NEW)
            .ordStatus(Fix44Values.OrdStatus.NEW)
            .symbol("VOD.L")
            .side(r.side())
            .leavesQty(new Decimal(r.qtyUnits(), 2))
            .cumQty(new Decimal(0, 0))
            .avgPx(new Decimal(0, 0))
            .finish();

    FieldIndex fields = new FieldIndex(256);
    MessageStructure structure = new MessageStructure(256, 10_000);
    ValidationResult result = new ValidationResult();
    new SwarTokenizer(DataFieldTags.defaults()).tokenize(buffer, enc.messageOffset(), len, fields);
    assertThat(new Validator(FIX44, ValidationSettings.DEFAULTS).validate(buffer, fields, structure, result))
        .as(result.describe())
        .isTrue();

    ExecutionReportDecoder dec = new ExecutionReportDecoder();
    dec.wrap(buffer, fields, structure);

    // generated decoder vs what was written
    assertThat(dec.msgSeqNum()).isEqualTo(r.seqNum());
    assertThat(dec.orderID().toString()).isEqualTo(r.orderId());
    assertThat(dec.side()).isEqualTo((byte) r.side());
    Decimal leaves = new Decimal();
    assertThat(dec.leavesQty(leaves)).isTrue();
    assertThat(leaves).isEqualTo(new Decimal(r.qtyUnits(), 2));

    // generated decoder vs runtime lookups
    assertThat(dec.execID().toString()).isEqualTo(text(buffer, fields, structure.indexAtTop(fields, 17)));
    int group = structure.findGroup(MessageStructure.TOP, 0, 453);
    NoPartyIDsDecoder parties = dec.noPartyIDs();
    assertThat(parties.count()).isEqualTo(group < 0 ? 0 : structure.entries(group)).isEqualTo(r.parties().size());
    for (int e = 0; parties.next(); e++) {
      String runtimeId = text(buffer, fields, structure.indexInEntry(fields, group, e, 448));
      assertThat(parties.partyID().toString()).isEqualTo(runtimeId).isEqualTo(r.parties().get(e).id());
      assertThat(parties.partyRole()).isEqualTo(r.parties().get(e).role());
    }
  }

  private static String text(Bytes b, FieldIndex fields, int i) {
    return new String(b.toByteArray(fields.valueOffset(i), fields.valueLength(i)), StandardCharsets.US_ASCII);
  }
}
