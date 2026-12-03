package dev.reviewbot.shared.github;

import java.net.URI;

import com.fasterxml.jackson.databind.JsonNode;

import dev.reviewbot.shared.failure.Dependency;
import dev.reviewbot.shared.failure.DependencyUnavailableException;
import dev.reviewbot.shared.failure.FailureClass;
import dev.reviewbot.shared.failure.ReviewFailureException;
import dev.reviewbot.shared.failure.TerminalReviewException;

/** Trades a fresh App JWT for an installation token, with the exchange's own failure rules. */
final class GitHubAppAuth {

  private final GitHubHttp http;
  private final AppJwtSigner signer;
  private final GitHubMetrics metrics;

  GitHubAppAuth(GitHubHttp http, AppJwtSigner signer, GitHubMetrics metrics) {
    this.http = http;
    this.signer = signer;
    this.metrics = metrics;
  }

  // A JWT rejected twice means our app id, key or clock is wrong (the retry re-signs within the
  // same second, so it only covers a transient 401): every installation fails alike, so it
  // alerts and parks the work without counters instead of dead-lettering each PR.
  InstallationToken exchange(long installationId) {
    try {
      return exchangeOnce(installationId);
    } catch (ReviewFailureException first) {
      if (!GitHubHttp.hasStatus(first, 401)) {
        throw relabelled(first, installationId);
      }
    }
    try {
      return exchangeOnce(installationId);
    } catch (ReviewFailureException second) {
      if (!GitHubHttp.hasStatus(second, 401)) {
        throw relabelled(second, installationId);
      }
      metrics.appCredentialsRejected();
      throw new DependencyUnavailableException(Dependency.GITHUB, second);
    }
  }

  private InstallationToken exchangeOnce(long installationId) {
    URI uri = http.uri("/app/installations/" + installationId + "/access_tokens");
    GitHubHttp.Response response = http.send("POST", uri, signer.sign(), null, headers -> {});
    JsonNode token = GitHubJson.read(response.body());
    return new InstallationToken(
        GitHubJson.text(token, "/token"), GitHubJson.instant(token, "/expires_at"));
  }

  // The classifier reads a GitHub 404 as PR_NOT_FOUND; here it means the installation is gone.
  private static ReviewFailureException relabelled(ReviewFailureException e, long installationId) {
    if (!GitHubHttp.hasStatus(e, 404)) {
      return e;
    }
    return new TerminalReviewException(
        FailureClass.INSTALLATION_REVOKED,
        "GitHub installation " + installationId + " not found",
        null,
        e.providerError().orElseThrow());
  }
}
