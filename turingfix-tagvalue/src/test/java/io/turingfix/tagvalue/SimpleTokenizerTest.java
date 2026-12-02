package io.turingfix.tagvalue;

class SimpleTokenizerTest extends TokenizerContractTest {

  @Override
  Tokenizer newTokenizer(DataFieldTags dataTags) {
    return new SimpleTokenizer(dataTags);
  }
}
