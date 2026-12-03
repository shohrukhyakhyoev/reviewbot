package dev.reviewbot.shared.crypto;

import software.amazon.awssdk.core.SdkBytes;
import software.amazon.awssdk.core.exception.SdkException;
import software.amazon.awssdk.services.kms.KmsClient;
import software.amazon.awssdk.services.kms.model.DataKeySpec;
import software.amazon.awssdk.services.kms.model.GenerateDataKeyResponse;
import software.amazon.awssdk.services.kms.model.IncorrectKeyException;
import software.amazon.awssdk.services.kms.model.InvalidCiphertextException;

/** AWS KMS behind the seam. The client (region, credentials, timeouts) is wired in E11. */
public final class AwsKmsKeyProvider implements KmsKeyProvider {

  private final KmsClient kms;
  private final String masterKeyId;

  public AwsKmsKeyProvider(KmsClient kms, String masterKeyId) {
    this.kms = kms;
    this.masterKeyId = masterKeyId;
  }

  @Override
  public DataKey generateDataKey() {
    try {
      GenerateDataKeyResponse response =
          kms.generateDataKey(r -> r.keyId(masterKeyId).keySpec(DataKeySpec.AES_256));
      return new DataKey(
          response.plaintext().asByteArray(), response.ciphertextBlob().asByteArray());
    } catch (SdkException e) {
      throw new KmsUnavailableException(e);
    }
  }

  @Override
  public byte[] decryptDataKey(byte[] encryptedDek) {
    try {
      return kms.decrypt(
              r -> r.keyId(masterKeyId).ciphertextBlob(SdkBytes.fromByteArray(encryptedDek)))
          .plaintext()
          .asByteArray();
    } catch (InvalidCiphertextException | IncorrectKeyException e) {
      throw new InvalidDataKeyException(e);
    } catch (SdkException e) {
      throw new KmsUnavailableException(e);
    }
  }
}
