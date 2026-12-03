package dev.reviewbot.shared.github;

/** One review on a PR; {@code authorLogin} is "" for a deleted user, so it never matches our bot. */
public record PullRequestReview(long id, String authorLogin, String body) {}
