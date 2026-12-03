package dev.reviewbot.shared.github;

import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.security.NoSuchAlgorithmException;
import java.security.Signature;
import java.util.Arrays;
import java.util.Base64;

final class TestKeys {

  static final KeyPair PAIR = generate();
  static final String PKCS8_PEM = pem("PRIVATE KEY", PAIR.getPrivate().getEncoded());
  static final String PKCS1_PEM = pem("RSA PRIVATE KEY", pkcs1(PAIR.getPrivate().getEncoded()));
  static final String PEM_FRAGMENT = PKCS1_PEM.lines().skip(3).findFirst().orElseThrow();

  private TestKeys() {}

  static boolean verifiesRs256(String signingInput, String base64UrlSignature)
      throws GeneralSecurityException {
    Signature rsa = Signature.getInstance("SHA256withRSA");
    rsa.initVerify(PAIR.getPublic());
    rsa.update(signingInput.getBytes(StandardCharsets.US_ASCII));
    return rsa.verify(Base64.getUrlDecoder().decode(base64UrlSignature));
  }

  private static KeyPair generate() {
    try {
      KeyPairGenerator generator = KeyPairGenerator.getInstance("RSA");
      generator.initialize(2048);
      return generator.generateKeyPair();
    } catch (NoSuchAlgorithmException e) {
      throw new IllegalStateException(e);
    }
  }

  // The JDK's PKCS#8 encoding of a 2048-bit key is a fixed 26-byte envelope around PKCS#1.
  private static byte[] pkcs1(byte[] pkcs8) {
    if (pkcs8[22] != 0x04 || pkcs8[23] != (byte) 0x82) {
      throw new IllegalStateException("unexpected PKCS#8 layout");
    }
    return Arrays.copyOfRange(pkcs8, 26, pkcs8.length);
  }

  private static String pem(String type, byte[] der) {
    String body = Base64.getMimeEncoder(64, "\n".getBytes(StandardCharsets.US_ASCII)).encodeToString(der);
    return "-----BEGIN " + type + "-----\n" + body + "\n-----END " + type + "-----\n";
  }
}
