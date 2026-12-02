/**
 * The FIX session protocol as pure logic: bytes and time in, messages and callbacks out. No
 * sockets, no threads - the engine (M5) drives it.
 */
module io.turingfix.session {
  requires transitive io.turingfix.core;
  requires transitive io.turingfix.tagvalue;
  requires transitive io.turingfix.dictionary;

  exports io.turingfix.session;
}
