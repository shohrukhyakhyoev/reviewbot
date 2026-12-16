package dev.reviewbot.shared.pipeline;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.catchThrowable;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoMoreInteractions;

import java.time.Instant;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InOrder;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import dev.reviewbot.shared.failure.Dependency;
import dev.reviewbot.shared.failure.DependencyUnavailableException;
import dev.reviewbot.shared.failure.Outcome;
import dev.reviewbot.shared.github.PullRequest;
import dev.reviewbot.shared.redis.DedupService;
import dev.reviewbot.shared.reviews.ClaimResult;
import dev.reviewbot.shared.reviews.ReviewKey;
import dev.reviewbot.shared.reviews.ReviewRepository;

@ExtendWith(MockitoExtension.class)
class ReviewFinalizeTest {

  // The live head SHA the gates proceeded with; the event may have named an older one.
  private static final ReviewKey LIVE_KEY = new ReviewKey(12345L, "acme/app", 17, "def456", 1);
  private static final GateResult.Proceed PROCEED =
      new GateResult.Proceed(
          LIVE_KEY,
          new PullRequest("open", false, false, "def456", "base000", Instant.EPOCH, "alice", null));
  private static final ClaimResult.Claimed CLAIM = new ClaimResult.Claimed(42L, 1, 0, null, null);

  @Mock private ReviewRepository reviews;
  @Mock private DedupService dedup;

  @Test
  void writesTheRowThenTheMarkerThenSucceeds() {
    Outcome outcome = finalizer().finish(PROCEED, CLAIM, 991L);

    assertThat(outcome).isInstanceOf(Outcome.Success.class);
    InOrder order = inOrder(reviews, dedup);
    order.verify(reviews).finalizeSucceeded(42L, 991L);
    order.verify(dedup).markReviewed(LIVE_KEY);
    order.verifyNoMoreInteractions();
  }

  @Test
  void anAdoptedIdIsRecordedTheSameWay() {
    Outcome outcome = finalizer().finish(PROCEED, CLAIM, 9001L);

    assertThat(outcome).isInstanceOf(Outcome.Success.class);
    InOrder order = inOrder(reviews, dedup);
    order.verify(reviews).finalizeSucceeded(42L, 9001L);
    order.verify(dedup).markReviewed(LIVE_KEY);
  }

  // A marker without the SUCCEEDED row would make step 1 skip a review the DB never recorded.
  @Test
  void aPostgresOutageOnTheRowWritesNoMarkerAndGoesUpUnchanged() {
    var outage = new DependencyUnavailableException(Dependency.POSTGRES, new RuntimeException());
    doThrow(outage).when(reviews).finalizeSucceeded(42L, 991L);

    Throwable thrown = catchThrowable(() -> finalizer().finish(PROCEED, CLAIM, 991L));

    assertThat(thrown).isSameAs(outage);
    verify(dedup, never()).markReviewed(any());
  }

  @Test
  void aRowThatChangedUnderUsWritesNoMarkerAndGoesUpUnchanged() {
    var changed = new IllegalStateException("row 42 changed since it was read");
    doThrow(changed).when(reviews).finalizeSucceeded(42L, 991L);

    Throwable thrown = catchThrowable(() -> finalizer().finish(PROCEED, CLAIM, 991L));

    assertThat(thrown).isSameAs(changed);
    verifyNoMoreInteractions(dedup);
  }

  private ReviewFinalize finalizer() {
    return new ReviewFinalize(reviews, dedup);
  }
}
