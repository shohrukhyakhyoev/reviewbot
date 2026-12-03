-- Spec 14.1 (S-5): the BYOK key is stored as four distinct fields, all set or all NULL.
ALTER TABLE installations RENAME COLUMN api_key_encrypted TO api_key_ciphertext;

ALTER TABLE installations
    ADD COLUMN api_key_encrypted_dek BYTEA,
    ADD COLUMN api_key_nonce         BYTEA,
    ADD COLUMN api_key_version       INT;

ALTER TABLE installations
    ADD CONSTRAINT installations_api_key_all_or_none
    CHECK (num_nonnulls(api_key_encrypted_dek, api_key_nonce, api_key_ciphertext, api_key_version) IN (0, 4));
