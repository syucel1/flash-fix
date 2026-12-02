package io.turingfix.session;

import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.io.IOException;
import java.net.URISyntaxException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;

/** Runs every script under src/test/resources/scripts against a FIX 4.4 acceptor. */
class AcceptanceScriptTest {

  static Stream<Path> scripts() throws IOException, URISyntaxException {
    Path dir = Path.of(AcceptanceScriptTest.class.getResource("/scripts").toURI());
    try (Stream<Path> files = Files.list(dir)) {
      return files.filter(p -> p.toString().endsWith(".def")).sorted().toList().stream();
    }
  }

  @ParameterizedTest(name = "{0}")
  @MethodSource("scripts")
  void script(Path script) throws IOException {
    ScriptRunner.fix44().run(Files.readString(script));
  }

  private static final String LOGON = """
      iCONNECT
      I8=FIX.4.4|35=A|34=1|49=TW|52=<TIME>|56=ISLD|98=0|108=30|
      """;

  @Test
  void aWrongExpectationFails() {
    assertThatThrownBy(() -> ScriptRunner.fix44().run(LOGON + "E8=FIX.4.4|35=A|34=1|49=ISLD|56=TW|98=0|108=60|"))
        .isInstanceOf(ScriptRunner.ScriptFailure.class)
        .hasMessageContaining("line 3");
  }

  @Test
  void leftoverMessagesFail() {
    assertThatThrownBy(() -> ScriptRunner.fix44().run(LOGON)).hasMessageContaining("unexpected messages");
  }

  @Test
  void aMissingDisconnectFails() {
    assertThatThrownBy(() -> ScriptRunner.fix44().run(LOGON + "E8=FIX.4.4|35=A|34=1|49=ISLD|56=TW|98=0|108=30|\neDISCONNECT"))
        .hasMessageContaining("still connected");
  }

  @Test
  void unknownCommandsFail() {
    assertThatThrownBy(() -> ScriptRunner.fix44().run("iCONECT")).hasMessageContaining("don't know what to do");
  }
}
