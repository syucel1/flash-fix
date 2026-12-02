package io.turingfix.tagvalue;

import static org.assertj.core.api.Assertions.assertThat;

import io.turingfix.core.buffer.Bytes;
import org.junit.jupiter.api.Test;

class MessagePrinterTest {

  @Test
  void printsTagsNamesAndHexForDataFields() {
    String wire = FixMessages.build("FIX.4.2", "35=0|95=2|96=\u0001ÿ|58=ok\u0007");
    Bytes b = FixMessages.bytes(wire);
    FieldIndex fields = new FieldIndex(16);
    new SimpleTokenizer(DataFieldTags.defaults()).tokenize(b, 0, wire.length(), fields);

    MessagePrinter printer =
        new MessagePrinter(t -> t == 35 ? "MsgType" : null, " ", DataFieldTags.defaults());
    String s = printer.print(b, fields);
    assertThat(s).startsWith("8=FIX.4.2 9=");
    assertThat(s).contains(" 35(MsgType)=0 95=2 96=0x01ff 58=ok\\x07 10=");
  }

  @Test
  void rawShowsSohAsPipe() {
    Bytes b = FixMessages.bytes("8=FIX\u00019=é\u0001");
    assertThat(MessagePrinter.raw(b, 0, 10)).isEqualTo("8=FIX|9=\\xe9|");
  }
}
