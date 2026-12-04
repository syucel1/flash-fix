/**
 * The FIX session protocol as pure logic: bytes and time in, messages and callbacks out. No
 * sockets, no threads - the engine (M5) drives it.
 */
module io.flashfix.session {
  requires transitive io.flashfix.core;
  requires transitive io.flashfix.tagvalue;
  requires transitive io.flashfix.dictionary;

  exports io.flashfix.session;
}
