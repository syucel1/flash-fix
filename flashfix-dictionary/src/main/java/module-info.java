/** FIX data dictionaries: the IR model, loaders and the runtime tables built from them. */
module io.flashfix.dictionary {
  requires transitive io.flashfix.core;
  requires transitive io.flashfix.tagvalue;
  requires java.xml;

  exports io.flashfix.dictionary;
  exports io.flashfix.dictionary.codec;
  exports io.flashfix.dictionary.runtime;
}
