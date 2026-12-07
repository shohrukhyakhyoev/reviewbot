package dev.reviewbot.shared.config;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;

import dev.reviewbot.shared.keys.PrKey;

class RepoConfigSourceTest {

  @Test
  void untilALoaderExistsEveryRepoGetsTheDefaults() {
    assertThat(RepoConfigSource.defaults().load(new PrKey(1L, "acme/app", 7)))
        .isSameAs(RepoConfig.DEFAULTS);
  }
}
