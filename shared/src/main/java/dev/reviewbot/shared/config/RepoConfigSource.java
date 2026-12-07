package dev.reviewbot.shared.config;

import dev.reviewbot.shared.keys.PrKey;

/**
 * Where a repo's {@code .reviewbot.yml} comes from (§7.1 step 7). Read once per attempt, before the
 * gates (step 2.5 needs {@code review_authors}), into {@code AttemptContext}; E9-2 adds the loader.
 */
@FunctionalInterface
public interface RepoConfigSource {

  RepoConfig load(PrKey pr);

  static RepoConfigSource defaults() {
    return pr -> RepoConfig.DEFAULTS;
  }
}
