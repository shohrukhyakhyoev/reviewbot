package dev.reviewbot.shared.pipeline;

import java.time.Instant;
import java.util.Objects;

import dev.reviewbot.shared.failure.FailureClass;
import dev.reviewbot.shared.failure.FailureKind;

/** Where a failed attempt goes next (§7.2): back to the retry topic, or into the DLQ. */
public sealed interface Hop {

  /** {@code counters} are what the retry record's headers carry to the next attempt. */
  record Retry(Instant notBefore, FailureClass failureClass, RetryCounters counters)
      implements Hop {
    public Retry {
      Objects.requireNonNull(notBefore, "notBefore");
      Objects.requireNonNull(failureClass, "failureClass");
      Objects.requireNonNull(counters, "counters");
      if (failureClass.kind() == FailureKind.TERMINAL || failureClass.kind() == FailureKind.SKIP) {
        throw new IllegalArgumentException(failureClass + " never goes to the retry topic");
      }
    }
  }

  /** {@code exception} is the one in hand: the DLQ envelope is built from it (C-2). */
  record DeadLetter(FailureClass failureClass, Throwable exception, RetryCounters counters)
      implements Hop {
    public DeadLetter {
      Objects.requireNonNull(failureClass, "failureClass");
      Objects.requireNonNull(exception, "exception");
      Objects.requireNonNull(counters, "counters");
      if (failureClass.kind() != FailureKind.TERMINAL) {
        throw new IllegalArgumentException(failureClass + " is not terminal");
      }
    }
  }
}
