package dev.reviewbot.shared.marker;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.CALLS_REAL_METHODS;
import static org.mockito.Mockito.mockStatic;
import static org.mockito.Mockito.times;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.HexFormat;
import java.util.List;
import java.util.concurrent.Callable;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.stream.IntStream;
import java.util.stream.Stream;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;
import org.mockito.MockedStatic;

import dev.reviewbot.shared.reviews.ReviewKey;

class MarkerCodecTest {

  static final byte[] SECRET = "0123456789abcdef0123456789abcdef".getBytes(StandardCharsets.US_ASCII);
  static final String SHA = "0123456789abcdef0123456789abcdef01234567";
  static final ReviewKey KEY = new ReviewKey(12345L, "acme/app", 17, SHA, 2);

  // Tag, inst, repo, pr, sha, round: each a 4-byte big-endian length, then its UTF-8 bytes.
  static final String GOLDEN_SIGNED_BYTES =
      "00000013726576696577626f743a6d61726b65723a7631"
          + "000000053132333435"
          + "0000000861636d652f617070"
          + "000000023137"
          + "00000028303132333435363738396162636465663031323334353637383961626364656630313233343536"
          + "37"
          + "0000000132";
  // HMAC-SHA256 of the bytes above under SECRET, computed outside Java (Python's hmac module).
  static final String GOLDEN_MARKER =
      "<!-- reviewbot:v1 inst=12345 repo=acme/app pr=17 sha=" + SHA + " round=2"
          + " sig=2dcb3820d48be9aabbfa812ab45fd98e76a4acdeb0a59693542bc840452d643c -->";

  private final MarkerCodec codec = new MarkerCodec(SECRET);

  @Test
  void theSignedBytesAreTheTaggedLengthPrefixedFieldsInOrder() {
    assertThat(HexFormat.of().formatHex(MarkerCodec.signedBytes(KEY))).isEqualTo(GOLDEN_SIGNED_BYTES);
  }

  @Test
  void rendersTheGoldenMarker() {
    assertThat(codec.render(KEY)).isEqualTo(GOLDEN_MARKER);
  }

  @Test
  void aRenderedMarkerIsExactlyWhatThePatternReads() {
    assertThat(MarkerCodec.MARKER.matcher(codec.render(KEY)).matches()).isTrue();
  }

  // Plain concatenation would sign "acme/app1"+"7" and "acme/app"+"17" as the same "acme/app17".
  @Test
  void tuplesThatConcatenateAlikeSignDifferently() {
    ReviewKey shifted = new ReviewKey(12345L, "acme/app1", 7, SHA, 2);

    assertThat(MarkerCodec.signedBytes(shifted)).isNotEqualTo(MarkerCodec.signedBytes(KEY));
    assertThat(sig(codec.render(shifted))).isNotEqualTo(sig(codec.render(KEY)));
  }

  @Test
  void anotherSecretSignsDifferently() {
    byte[] other = "fedcba9876543210fedcba9876543210".getBytes(StandardCharsets.US_ASCII);

    assertThat(sig(new MarkerCodec(other).render(KEY))).isNotEqualTo(sig(codec.render(KEY)));
  }

  @Test
  void changingTheSecretArrayAfterConstructionChangesNothing() {
    byte[] secret = SECRET.clone();
    MarkerCodec copy = new MarkerCodec(secret);
    secret[0] ^= 1;

    assertThat(copy.render(KEY)).isEqualTo(GOLDEN_MARKER);
  }

  @Test
  void aSecretShorterThan32BytesIsRefused() {
    assertThatThrownBy(() -> new MarkerCodec(new byte[31])).isInstanceOf(IllegalArgumentException.class);
    assertThatThrownBy(() -> new MarkerCodec(null)).isInstanceOf(IllegalArgumentException.class);
  }

  static Stream<ReviewKey> keysAMarkerCannotCarry() {
    return Stream.of(
        new ReviewKey(12345L, "acme/app", 17, SHA.toUpperCase(java.util.Locale.ROOT), 2),
        new ReviewKey(12345L, "acme/app", 17, "abc -->", 2),
        new ReviewKey(12345L, "acme/app", 17, "", 2),
        new ReviewKey(12345L, "acme/app", 17, "a".repeat(65), 2),
        new ReviewKey(12345L, "acme/app", 17, SHA, 0),
        new ReviewKey(12345L, "acme app", 17, SHA, 2),
        new ReviewKey(0L, "acme/app", 17, SHA, 2),
        new ReviewKey(12345L, "acme/app", 0, SHA, 2));
  }

  @ParameterizedTest
  @MethodSource("keysAMarkerCannotCarry")
  void aKeyTheMarkerCouldNotReadBackIsRefused(ReviewKey key) {
    assertThatThrownBy(() -> codec.render(key)).isInstanceOf(IllegalArgumentException.class);
  }

  @Test
  void drainersRenderingAtOnceAllGetTheSameMarker() throws Exception {
    List<Callable<String>> renders = IntStream.range(0, 200).<Callable<String>>mapToObj(i -> () -> codec.render(KEY)).toList();
    try (ExecutorService threads = Executors.newFixedThreadPool(8)) {
      for (Future<String> marker : threads.invokeAll(renders)) {
        assertThat(marker.get()).isEqualTo(GOLDEN_MARKER);
      }
    }
  }

  @Test
  void ourMarkerAtTheEndOfAReviewGivesBackItsKey() {
    assertThat(codec.verify("**reviewbot** reviewed `0123456`: no significant issues.\n\n" + GOLDEN_MARKER))
        .hasValue(KEY);
  }

  static Stream<String> markersWithOneFieldChanged() {
    return Stream.of(
        GOLDEN_MARKER.replace("inst=12345", "inst=12346"),
        GOLDEN_MARKER.replace("repo=acme/app", "repo=acme/apq"),
        GOLDEN_MARKER.replace("pr=17", "pr=18"),
        GOLDEN_MARKER.replace("sha=0123", "sha=1123"),
        GOLDEN_MARKER.replace("round=2", "round=3"),
        GOLDEN_MARKER.replace("sig=2dcb", "sig=2dcc"));
  }

  @ParameterizedTest
  @MethodSource("markersWithOneFieldChanged")
  void anyChangedFieldFailsVerification(String tampered) {
    assertThat(codec.verify("text\n\n" + tampered)).isEmpty();
  }

  @Test
  void aMarkerSignedWithAnotherSecretFailsVerification() {
    byte[] other = "fedcba9876543210fedcba9876543210".getBytes(StandardCharsets.US_ASCII);

    assertThat(codec.verify(new MarkerCodec(other).render(KEY))).isEmpty();
  }

  static Stream<String> bodiesWithoutAWholeMarker() {
    return Stream.of(
        "",
        "LGTM",
        GOLDEN_MARKER.substring(0, GOLDEN_MARKER.length() - 4),
        GOLDEN_MARKER.replace("<!-- ", "<!--"),
        GOLDEN_MARKER.toUpperCase(java.util.Locale.ROOT),
        GOLDEN_MARKER.replace("inst=12345", "inst=99999999999999999999"),
        GOLDEN_MARKER.replace("pr=17", "pr=9999999999"),
        GOLDEN_MARKER.replace("round=2", "round=9999999999"));
  }

  // Overflowing numbers are in the list because parsing them throws unless verify guards it.
  @ParameterizedTest
  @MethodSource("bodiesWithoutAWholeMarker")
  void aBodyWithoutAWholeValidMarkerIsNotOursAndNeverThrows(String body) {
    assertThat(codec.verify(body)).isEmpty();
  }

  // Model text can quote a marker-shaped line (in a code block, say); ours is always the last one.
  @Test
  void onlyTheLastMarkerInABodyCounts() {
    ReviewKey other = new ReviewKey(12345L, "acme/app", 99, SHA, 2);
    String fakeFirst = "```\n" + GOLDEN_MARKER.replace("pr=17", "pr=99") + "\n```\n\n" + GOLDEN_MARKER;
    String realFirst = codec.render(other) + "\n\n" + GOLDEN_MARKER.replace("sig=2dcb", "sig=2dcc");

    assertThat(codec.verify(fakeFirst)).hasValue(KEY);
    assertThat(codec.verify(realFirst)).isEmpty();
  }

  @Test
  void signaturesAreComparedInConstantTime() {
    try (MockedStatic<MessageDigest> digest = mockStatic(MessageDigest.class, CALLS_REAL_METHODS)) {
      codec.verify(GOLDEN_MARKER);
      codec.verify(GOLDEN_MARKER.replace("sig=2dcb", "sig=2dcc"));

      digest.verify(() -> MessageDigest.isEqual(any(byte[].class), any(byte[].class)), times(2));
    }
  }

  private static String sig(String marker) {
    return marker.substring(marker.indexOf("sig=") + 4, marker.indexOf(" -->"));
  }
}
