package io.turingfix.tagvalue;

import io.turingfix.core.HotPath;
import java.util.Arrays;

/**
 * Pairs of Length / data fields. A data field may contain SOH, so the tokenizer has to skip it
 * using the length that came before it instead of scanning for the delimiter.
 *
 * <p>The defaults cover the standard FIX 4.x / 5.0 pairs; dictionaries add their own (M3).
 */
@HotPath
public final class DataFieldTags {

  private static final int[][] STANDARD = {
    {90, 91}, // SecureDataLen / SecureData
    {93, 89}, // SignatureLength / Signature
    {95, 96}, // RawDataLength / RawData
    {212, 213}, // XmlDataLen / XmlData
    {348, 349}, // EncodedIssuerLen / EncodedIssuer
    {350, 351}, // EncodedSecurityDescLen / EncodedSecurityDesc
    {352, 353}, // EncodedListExecInstLen / EncodedListExecInst
    {356, 357}, // EncodedSubjectLen / EncodedSubject
    {358, 359}, // EncodedHeadlineLen / EncodedHeadline
    {360, 361}, // EncodedAllocTextLen / EncodedAllocText
    {362, 363}, // EncodedUnderlyingIssuerLen / EncodedUnderlyingIssuer
    {364, 365}, // EncodedUnderlyingSecurityDescLen / EncodedUnderlyingSecurityDesc
    {445, 446}, // EncodedListStatusTextLen / EncodedListStatusText
    {618, 619}, // EncodedLegIssuerLen / EncodedLegIssuer
    {621, 622}, // EncodedLegSecurityDescLen / EncodedLegSecurityDesc
  };

  private static final DataFieldTags DEFAULTS = build(STANDARD);

  // dataTagByLengthTag[lengthTag] = dataTag, 0 if not a length tag
  private final int[] dataTagByLengthTag;

  private DataFieldTags(int[] table) {
    this.dataTagByLengthTag = table;
  }

  public static DataFieldTags defaults() {
    return DEFAULTS;
  }

  /** Defaults plus extra {lengthTag, dataTag} pairs, e.g. from a dialect. */
  public static DataFieldTags withExtra(int[][] extra) {
    int[][] all = Arrays.copyOf(STANDARD, STANDARD.length + extra.length);
    System.arraycopy(extra, 0, all, STANDARD.length, extra.length);
    return build(all);
  }

  private static DataFieldTags build(int[][] pairs) {
    int max = 0;
    for (int[] p : pairs) {
      max = Math.max(max, p[0]);
    }
    int[] table = new int[max + 1];
    for (int[] p : pairs) {
      table[p[0]] = p[1];
    }
    return new DataFieldTags(table);
  }

  /** The data tag that follows this length tag, or 0. */
  public int dataTagFor(int lengthTag) {
    return lengthTag < dataTagByLengthTag.length ? dataTagByLengthTag[lengthTag] : 0;
  }
}
