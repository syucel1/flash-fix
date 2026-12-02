/** FIX data dictionaries: the IR model, loaders and the runtime tables built from them. */
module io.turingfix.dictionary {
  requires transitive io.turingfix.core;
  requires transitive io.turingfix.tagvalue;
  requires java.xml;

  exports io.turingfix.dictionary;
  exports io.turingfix.dictionary.codec;
  exports io.turingfix.dictionary.runtime;
}
