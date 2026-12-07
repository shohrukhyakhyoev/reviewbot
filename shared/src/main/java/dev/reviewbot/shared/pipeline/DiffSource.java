package dev.reviewbot.shared.pipeline;

/**
 * §7.1 step 8: what to review and from which base. The diff is of the live head in
 * {@code proceed.key()} and nothing newer, whatever is pushed meanwhile. E9-3 puts the base lookup
 * and incremental compare in front of {@link FullPrDiffSource}, which stays its fallback.
 */
@FunctionalInterface
public interface DiffSource {

  ReviewDiff diffFor(GateResult.Proceed proceed);
}
