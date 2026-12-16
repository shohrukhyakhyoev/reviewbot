package dev.reviewbot.shared.pipeline;

import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Instant;

import org.junit.jupiter.api.Test;

import dev.reviewbot.shared.config.RepoConfig;
import dev.reviewbot.shared.failure.Outcome;

class GateResultTest {

  @Test
  void aGateCannotEndInSuccess() {
    assertThatThrownBy(() -> new GateResult.Stop(Outcome.SUCCESS))
        .isInstanceOf(IllegalArgumentException.class);
    assertThatCode(() -> new GateResult.Stop(Outcome.Skip.NO_CLASS)).doesNotThrowAnyException();
  }

  @Test
  void nullPartsAreRejected() {
    assertThatThrownBy(() -> new GateResult.Stop(null)).isInstanceOf(NullPointerException.class);
    assertThatThrownBy(() -> new GateResult.Proceed(null, null))
        .isInstanceOf(NullPointerException.class);
    assertThatThrownBy(() -> new AttemptContext(null, RetryCounters.NONE, RepoConfig.DEFAULTS, RecordSources.ANY))
        .isInstanceOf(NullPointerException.class);
    assertThatThrownBy(() -> new AttemptContext(Instant.EPOCH, null, RepoConfig.DEFAULTS, RecordSources.ANY))
        .isInstanceOf(NullPointerException.class);
    assertThatThrownBy(() -> new AttemptContext(Instant.EPOCH, RetryCounters.NONE, null, RecordSources.ANY))
        .isInstanceOf(NullPointerException.class);
  }
}
