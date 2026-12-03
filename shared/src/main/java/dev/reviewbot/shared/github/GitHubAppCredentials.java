package dev.reviewbot.shared.github;

import java.io.ByteArrayOutputStream;
import java.security.GeneralSecurityException;
import java.security.KeyFactory;
import java.security.PrivateKey;
import java.security.spec.PKCS8EncodedKeySpec;
import java.util.Base64;
import java.util.Objects;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** The GitHub App's identity: app id and private key. Prints without the key. */
public record GitHubAppCredentials(long appId, PrivateKey privateKey) {

  // Only the text between the markers is key: openssl exports put "Bag Attributes" lines before it.
  private static final Pattern PEM_BODY =
      Pattern.compile("-----BEGIN ((?:RSA )?PRIVATE KEY)-----(.*?)-----END \\1-----", Pattern.DOTALL);
  private static final byte[] RSA_ALGORITHM_IDENTIFIER = {
    0x30, 0x0d, 0x06, 0x09, 0x2a, (byte) 0x86, 0x48, (byte) 0x86, (byte) 0xf7, 0x0d, 0x01, 0x01,
    0x01, 0x05, 0x00
  };

  public GitHubAppCredentials {
    if (appId < 1) {
      throw new IllegalArgumentException("appId must be >= 1, got " + appId);
    }
    Objects.requireNonNull(privateKey, "privateKey");
  }

  /** Accepts GitHub's download (PKCS#1) and PKCS#8. Error messages never quote the input. */
  public static GitHubAppCredentials fromPem(long appId, String pem) {
    if (pem == null || pem.isBlank()) {
      throw new IllegalArgumentException("GitHub App private key is missing");
    }
    Matcher block = PEM_BODY.matcher(pem.replace("\\n", "\n").replace("\\r", ""));
    if (!block.find()) {
      throw new IllegalArgumentException("GitHub App private key is not an RSA PEM");
    }
    boolean pkcs1 = block.group(1).equals("RSA PRIVATE KEY");
    return new GitHubAppCredentials(appId, parseRsaKey(block.group(2), pkcs1));
  }

  private static PrivateKey parseRsaKey(String base64, boolean pkcs1) {
    try {
      byte[] der = Base64.getMimeDecoder().decode(base64);
      byte[] pkcs8 = pkcs1 ? wrapPkcs1(der) : der;
      return KeyFactory.getInstance("RSA").generatePrivate(new PKCS8EncodedKeySpec(pkcs8));
    } catch (IllegalArgumentException | GeneralSecurityException e) {
      // The cause is dropped: some providers quote the bytes they could not parse.
      throw new IllegalArgumentException("GitHub App private key cannot be read");
    }
  }

  // The JDK reads only PKCS#8, which is PKCS#1 inside a small envelope:
  // SEQUENCE { INTEGER 0, AlgorithmIdentifier rsaEncryption, OCTET STRING pkcs1 }.
  private static byte[] wrapPkcs1(byte[] pkcs1) {
    ByteArrayOutputStream body = new ByteArrayOutputStream();
    body.writeBytes(new byte[] {0x02, 0x01, 0x00});
    body.writeBytes(RSA_ALGORITHM_IDENTIFIER);
    body.write(0x04);
    body.writeBytes(derLength(pkcs1.length));
    body.writeBytes(pkcs1);
    ByteArrayOutputStream sequence = new ByteArrayOutputStream();
    sequence.write(0x30);
    sequence.writeBytes(derLength(body.size()));
    sequence.writeBytes(body.toByteArray());
    return sequence.toByteArray();
  }

  private static byte[] derLength(int length) {
    if (length < 0x80) {
      return new byte[] {(byte) length};
    }
    int bytes = (Integer.SIZE - Integer.numberOfLeadingZeros(length) + 7) / 8;
    byte[] out = new byte[bytes + 1];
    out[0] = (byte) (0x80 | bytes);
    for (int i = bytes; i >= 1; i--) {
      out[i] = (byte) length;
      length >>>= 8;
    }
    return out;
  }

  @Override
  public String toString() {
    return "GitHubAppCredentials[appId=" + appId + ", privateKey=***]";
  }
}
