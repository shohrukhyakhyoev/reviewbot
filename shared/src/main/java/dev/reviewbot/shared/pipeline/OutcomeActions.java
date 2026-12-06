package dev.reviewbot.shared.pipeline;

import dev.reviewbot.shared.envelope.ReviewRequestedEnvelope;
import dev.reviewbot.shared.failure.Outcome;
import dev.reviewbot.shared.reviews.ClaimResult;
import dev.reviewbot.shared.reviews.ReviewKey;

/**
 * The §7.2 actions for one outcome, in §7.2's order: DEFER, TRANSIENT and BREAKER_PARKED write the
 * row, then produce to retry; TERMINAL produces to the DLQ first, then writes {@code FAILED} (C-6),
 * so a failed DLQ produce leaves a row the next attempt can still dead-letter. {@link LockedReview}
 * runs them before it releases the PR lock, so no other worker can take over a row that is still
 * being parked (E5-9b implements them).
 *
 * <p>Throw only if nothing was produced: the caller then routes the failure as a fresh outcome.
 * Once the produce has landed, the record's next hop exists, so a later failure (say, the row
 * update on a Postgres outage) must be logged, not thrown, or the record is routed twice.
 */
public interface OutcomeActions {

  /** This attempt owns {@code row}: park it, fail it, or (on SUCCESS, already finalized) nothing. */
  void onClaimed(
      Outcome outcome,
      ClaimResult.Claimed row,
      ReviewRequestedEnvelope event,
      AttemptContext ctx);

  /**
   * This attempt owns no row: never park or update a row by id. A TERMINAL still upserts its
   * {@code FAILED} row by {@code key}, the live-SHA key step 6 acted on, never the event's SHA
   * (C-6; a row on a superseded SHA would make a later revert to it look already failed, P1-1).
   */
  void onUnclaimed(
      Outcome outcome, ReviewKey key, ReviewRequestedEnvelope event, AttemptContext ctx);
}
