package dev.reviewbot.shared.marker;

import java.io.ByteArrayOutputStream;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.util.HexFormat;
import java.util.List;
import java.util.Optional;
import java.util.regex.MatchResult;
import java.util.regex.Pattern;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;

import dev.reviewbot.shared.reviews.ReviewKey;

/**
 * The hidden marker that ends every review we post (§7.1 12c): it names the reviewed (inst, repo,
 * pr, sha, round) and signs them, so only a holder of the secret can make one that verifies (S-2).
 */
public final class MarkerCodec {

  static final String ALGORITHM = "HmacSHA256";
  static final int MIN_SECRET_BYTES = 32;
  // Keeps a marker signature distinct from any other HMAC ever made with the same secret.
  static final String DOMAIN_TAG = "reviewbot:marker:v1";

  /** Exactly what {@link #render} writes; groups: inst, repo, pr, sha, round, sig. */
  static final Pattern MARKER =
      Pattern.compile(
          "<!-- reviewbot:v1 inst=([1-9][0-9]{0,18}) repo=([A-Za-z0-9._-]+/[A-Za-z0-9._-]+)"
              + " pr=([1-9][0-9]{0,9}) sha=([0-9a-f]{1,64}) round=([1-9][0-9]{0,9})"
              + " sig=([0-9a-f]{64}) -->");

  private static final Pattern SHA = Pattern.compile("[0-9a-f]{1,64}");

  private final SecretKeySpec secret;

  public MarkerCodec(byte[] secret) {
    if (secret == null || secret.length < MIN_SECRET_BYTES) {
      throw new IllegalArgumentException(
          "the marker secret must be at least " + MIN_SECRET_BYTES + " bytes");
    }
    this.secret = new SecretKeySpec(secret, ALGORITHM);
  }

  public String render(ReviewKey key) {
    requireRenderable(key);
    return "<!-- reviewbot:v1 inst="
        + key.installationId()
        + " repo="
        + key.repoFullName()
        + " pr="
        + key.prNumber()
        + " sha="
        + key.headSha()
        + " round="
        + key.round()
        + " sig="
        + HexFormat.of().formatHex(sign(key))
        + " -->";
  }

  /** The key named by the last marker in {@code reviewBody}, only if we signed it; never throws. */
  public Optional<ReviewKey> verify(String reviewBody) {
    return MARKER
        .matcher(reviewBody)
        .results()
        .reduce((earlier, later) -> later)
        .flatMap(marker -> keyOf(marker).filter(key -> sealMatches(key, marker.group(6))));
  }

  // A number too large to parse means "not ours", never a failure: a hostile comment must not
  // make every later attempt throw.
  private static Optional<ReviewKey> keyOf(MatchResult marker) {
    try {
      return Optional.of(
          new ReviewKey(
              Long.parseLong(marker.group(1)),
              marker.group(2),
              Integer.parseInt(marker.group(3)),
              marker.group(4),
              Integer.parseInt(marker.group(5))));
    } catch (NumberFormatException e) {
      return Optional.empty();
    }
  }

  private boolean sealMatches(ReviewKey key, String sigHex) {
    return MessageDigest.isEqual(sign(key), HexFormat.of().parseHex(sigHex));
  }

  private byte[] sign(ReviewKey key) {
    try {
      Mac mac = Mac.getInstance(ALGORITHM);
      mac.init(secret);
      return mac.doFinal(signedBytes(key));
    } catch (GeneralSecurityException e) {
      throw new IllegalStateException(ALGORITHM + " unavailable", e);
    }
  }

  // Each field is length-prefixed, so no two different tuples can ever sign the same bytes.
  static byte[] signedBytes(ReviewKey key) {
    ByteArrayOutputStream out = new ByteArrayOutputStream();
    List<String> fields =
        List.of(
            DOMAIN_TAG,
            Long.toString(key.installationId()),
            key.repoFullName(),
            Integer.toString(key.prNumber()),
            key.headSha(),
            Integer.toString(key.round()));
    for (String field : fields) {
      byte[] bytes = field.getBytes(StandardCharsets.UTF_8);
      out.writeBytes(ByteBuffer.allocate(Integer.BYTES).putInt(bytes.length).array());
      out.writeBytes(bytes);
    }
    return out.toByteArray();
  }

  // Render only what MARKER can read back: a marker we cannot verify later protects nothing.
  private static void requireRenderable(ReviewKey key) {
    key.prKey(); // its constructor validates inst, repo and pr; the value is not needed
    if (!SHA.matcher(key.headSha()).matches()) {
      throw new IllegalArgumentException("headSha must be lowercase hex, got " + key.headSha());
    }
    if (key.round() < 1) {
      throw new IllegalArgumentException("round must be >= 1, got " + key.round());
    }
  }
}
