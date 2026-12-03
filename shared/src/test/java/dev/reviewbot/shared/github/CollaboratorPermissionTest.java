package dev.reviewbot.shared.github;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

class CollaboratorPermissionTest {

  @ParameterizedTest
  @CsvSource({
    "admin, ADMIN, true",
    "write, WRITE, true",
    "WRITE, WRITE, true",
    "read, READ, false",
    "none, NONE, false",
    // A value GitHub might add later must not grant a review (fail closed).
    "superuser, NONE, false"
  })
  void readsGitHubsValueAndFailsClosed(String value, CollaboratorPermission expected, boolean canWrite) {
    CollaboratorPermission permission = CollaboratorPermission.fromGitHub(value);

    assertThat(permission).isEqualTo(expected);
    assertThat(permission.canWrite()).isEqualTo(canWrite);
  }
}
