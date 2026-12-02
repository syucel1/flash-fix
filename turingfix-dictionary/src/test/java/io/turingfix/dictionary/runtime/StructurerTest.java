package io.turingfix.dictionary.runtime;

import static io.turingfix.dictionary.runtime.Fix44Messages.HEADER;
import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;

class StructurerTest {

  private final Fix44Messages msgs = new Fix44Messages();

  @Test
  void headerBodyAndTrailerBoundaries() {
    assertThat(msgs.structure(Fix44Messages.ORDER)).isEqualTo(-1);
    MessageStructure s = msgs.structure;
    assertThat(s.layout().name()).isEqualTo("NewOrderSingle");
    assertThat(s.headerEnd()).isEqualTo(7); // 8 9 35 49 56 34 52
    assertThat(s.trailerStart()).isEqualTo(s.fieldCount() - 1); // just 10
    assertThat(s.isHeader(2)).isTrue();
    assertThat(s.isTrailer(s.fieldCount() - 1)).isTrue();
    assertThat(s.groupCount()).isZero();
  }

  @Test
  void nestedGroupsAreIndexed() {
    String body =
        HEADER
            + "11=O1|453=2|448=P1|447=D|452=1|802=2|523=S1|803=1|523=S2|803=2"
            + "|448=P2|447=D|452=3|21=1|55=VOD.L|54=1|60=20261201-10:00:00.000|38=100|40=2";
    assertThat(msgs.structure(body)).isEqualTo(-1);
    MessageStructure s = msgs.structure;
    var fields = msgs.fields;

    int parties = s.findGroup(MessageStructure.TOP, 0, 453);
    assertThat(parties).isEqualTo(0);
    assertThat(s.declaredEntries(parties)).isEqualTo(2);
    assertThat(s.entries(parties)).isEqualTo(2);

    int p1 = s.indexInEntry(fields, parties, 0, 448);
    int p2 = s.indexInEntry(fields, parties, 1, 448);
    assertThat(msgs.buffer.getByte(fields.valueOffset(p1) + 1)).isEqualTo((byte) '1');
    assertThat(msgs.buffer.getByte(fields.valueOffset(p2) + 1)).isEqualTo((byte) '2');
    assertThat(s.indexInEntry(fields, parties, 1, 802)).isEqualTo(-1);

    int subs = s.findGroup(parties, 0, 802);
    assertThat(subs).isEqualTo(1);
    assertThat(s.parentOf(subs)).isEqualTo(parties);
    assertThat(s.entries(subs)).isEqualTo(2);
    assertThat(s.findGroup(parties, 1, 802)).isEqualTo(-1);
    int s2 = s.indexInEntry(fields, subs, 1, 523);
    assertThat(s.ownerOf(s2)).isEqualTo(subs);
    assertThat(s.entryOf(s2)).isEqualTo(1);

    // body fields after the group are back at the top level
    int symbol = s.indexAtTop(fields, 55);
    assertThat(s.ownerOf(symbol)).isEqualTo(MessageStructure.TOP);
    assertThat(s.entryEnd(parties, 1)).isEqualTo(s.indexAtTop(fields, 21));
  }

  @Test
  void sameGroupInDifferentEntriesIsNotADuplicate() {
    String body =
        HEADER
            + "11=O1|453=2|448=P1|447=D|452=1|802=1|523=S1|803=1"
            + "|448=P2|447=D|452=3|802=1|523=S2|803=2|21=1|55=VOD.L|54=1|60=20261201-10:00:00.000|38=100|40=2";
    assertThat(msgs.structure(body)).isEqualTo(-1);
    assertThat(msgs.structure.groupCount()).isEqualTo(3);
  }

  @Test
  void structureIsReusable() {
    msgs.structure(HEADER + "11=O1|453=1|448=P1|447=D|452=1|21=1|55=VOD.L|54=1|60=20261201-10:00:00.000|38=100|40=2");
    assertThat(msgs.structure.groupCount()).isEqualTo(1);
    msgs.structure(Fix44Messages.ORDER);
    assertThat(msgs.structure.groupCount()).isZero();
    assertThat(msgs.structure.errorReason()).isEqualTo(-1);
  }
}
