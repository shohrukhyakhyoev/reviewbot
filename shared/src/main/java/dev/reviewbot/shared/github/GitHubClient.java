package dev.reviewbot.shared.github;

import java.net.ConnectException;
import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpConnectTimeoutException;
import java.net.http.HttpHeaders;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.function.Consumer;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import com.fasterxml.jackson.databind.JsonNode;

import dev.reviewbot.shared.config.ReviewbotProperties;
import dev.reviewbot.shared.failure.FailureClass;
import dev.reviewbot.shared.failure.ProviderError;
import dev.reviewbot.shared.failure.ReviewFailureException;
import dev.reviewbot.shared.failure.TerminalReviewException;
import dev.reviewbot.shared.failure.TransientReviewException;
import dev.reviewbot.shared.keys.PrKey;
import dev.reviewbot.shared.provider.CallDecorator;
import dev.reviewbot.shared.review.Diff;
import dev.reviewbot.shared.review.DiffFile;

/** The pipeline's GitHub client: auth is invisible, failures leave classified. */
public final class GitHubClient implements AutoCloseable {

  public static final String DEFAULT_BASE_URL = "https://api.github.com";
  static final int PAGE_SIZE = 100;
  // GitHub lists at most 300 files for a comparison; exactly 300 is also reported as cut.
  static final int MAX_COMPARED_FILES = 300;
  // No listing we read comes near this; more pages means a broken link chain.
  static final int MAX_PAGES = 100;

  private static final Pattern LINK_VALUE = Pattern.compile("<([^>]*)>([^<]*)");
  // RFC 8288: rel may be unquoted, follow other parameters, and hold several space-separated types.
  private static final Pattern REL =
      Pattern.compile("(?i);\\s*rel\\s*=\\s*(?:\"([^\"]*)\"|([^\\s;,]+))");

  private final GitHubHttp http;
  private final AppJwtSigner appSigner;
  private final InstallationTokenCache tokens;
  private final GitHubMetrics metrics;

  public GitHubClient(
      GitHubAppCredentials credentials,
      String baseUrl,
      ReviewbotProperties.Timeouts timeouts,
      Clock clock,
      CallDecorator decorator,
      GitHubMetrics metrics) {
    this.http =
        new GitHubHttp(baseUrl, timeouts.githubConnect(), timeouts.githubRead(), decorator, clock);
    this.appSigner = new AppJwtSigner(credentials, clock);
    GitHubAppAuth auth = new GitHubAppAuth(http, appSigner, metrics);
    this.tokens = new InstallationTokenCache(auth::exchange, clock);
    this.metrics = metrics;
  }

  public PullRequest getPullRequest(PrKey pr) {
    JsonNode node = GitHubJson.read(get(pr.installationId(), http.uri(pullPath(pr))).body());
    return new PullRequest(
        GitHubJson.text(node, "/state"),
        GitHubJson.bool(node, "/merged"),
        GitHubJson.bool(node, "/draft"),
        GitHubJson.text(node, "/head/sha"),
        GitHubJson.text(node, "/base/sha"),
        GitHubJson.instant(node, "/updated_at"),
        GitHubJson.text(node, "/user/login"),
        GitHubJson.textOrNull(node, "/author_association"));
  }

  /**
   * The changes between two commits, pinned to them: a push during the call cannot change what
   * comes back. BASE...HEAD diffs from their merge base, like the PR's own file list (⚠ VERIFY on
   * a real PR, §19 #10). The files come whole on the first page, so no commits are asked for.
   */
  public Diff compareFiles(PrKey pr, String baseSha, String headSha) {
    String path =
        "/repos/" + pr.repoFullName() + "/compare/" + pathSegment(baseSha) + "..." + pathSegment(headSha);
    JsonNode comparison = GitHubJson.read(get(pr.installationId(), http.uri(path + "?per_page=1")).body());
    List<DiffFile> files = new ArrayList<>();
    GitHubJson.arrayAt(comparison, "/files").forEach(file -> files.add(diffFile(file)));
    return new Diff(files, files.size() >= MAX_COMPARED_FILES);
  }

  // No patch means a binary file (an explicit 0 changed lines) or a text diff too large for
  // GitHub to send. Without a readable count we cannot tell, so it counts as omitted.
  private static DiffFile diffFile(JsonNode file) {
    String patch = GitHubJson.textOrEmpty(file, "/patch");
    JsonNode changes = file.get("changes");
    boolean noChanges = changes != null && changes.isIntegralNumber() && changes.asLong() == 0;
    boolean omitted = patch.isEmpty() && !noChanges;
    return new DiffFile(
        GitHubJson.text(file, "/filename"), patch, GitHubJson.text(file, "/status"), omitted);
  }

  /** Posts a COMMENT review and returns its id. */
  public long createReview(PrKey pr, String body) {
    if (body == null || body.isBlank()) {
      throw new IllegalArgumentException("review body must not be blank");
    }
    String request = GitHubJson.write(Map.of("event", "COMMENT", "body", body));
    GitHubHttp.Response response =
        send(pr.installationId(), "POST", http.uri(pullPath(pr) + "/reviews"), request);
    return GitHubJson.number(GitHubJson.read(response.body()), "/id");
  }

  /**
   * The reviews {@code authorLogin} posted on the PR, read from every page. Anyone can post reviews,
   * so other authors' bodies are dropped page by page instead of held: their count and size are
   * not ours to bound.
   */
  public List<PullRequestReview> listReviewsBy(PrKey pr, String authorLogin) {
    Objects.requireNonNull(authorLogin, "authorLogin");
    List<PullRequestReview> reviews = new ArrayList<>();
    forEachListed(
        pr.installationId(),
        pullPath(pr) + "/reviews",
        review -> {
          String login = GitHubJson.textOrEmpty(review, "/user/login");
          if (authorLogin.equals(login)) {
            reviews.add(
                new PullRequestReview(
                    GitHubJson.number(review, "/id"), login, GitHubJson.textOrEmpty(review, "/body")));
          }
        });
    return List.copyOf(reviews);
  }

  /** The App's own slug ({@code GET /app}, signed as the App): its bot user's login is slug + "[bot]". */
  public String appSlug() {
    GitHubHttp.Response response =
        http.send("GET", http.uri("/app"), appSigner.sign(), null, headers -> {});
    return GitHubJson.text(GitHubJson.read(response.body()), "/slug");
  }

  /** A login GitHub does not know (a bot, a deleted account) has no permission: NONE. */
  public CollaboratorPermission getCollaboratorPermission(PrKey pr, String login) {
    if (login == null || login.isBlank()) {
      throw new IllegalArgumentException("login must not be blank");
    }
    String path =
        "/repos/" + pr.repoFullName() + "/collaborators/" + pathSegment(login) + "/permission";
    GitHubHttp.Response response;
    try {
      response = get(pr.installationId(), http.uri(path));
    } catch (ReviewFailureException e) {
      // Only this endpoint's own 404 (classified PR_NOT_FOUND) can be about the login; a 404 from
      // the token exchange is already INSTALLATION_REVOKED. GitHub also answers 404 when the repo is
      // gone or no longer in the installation: then the repo check below fails as PR_NOT_FOUND.
      if (e.failureClass() != FailureClass.PR_NOT_FOUND) {
        throw e;
      }
      get(pr.installationId(), http.uri("/repos/" + pr.repoFullName()));
      return CollaboratorPermission.NONE;
    }
    JsonNode node = GitHubJson.read(response.body());
    return CollaboratorPermission.fromGitHub(GitHubJson.text(node, "/permission"));
  }

  /** Releases the HTTP client's connections and selector thread. */
  @Override
  public void close() {
    http.close();
  }

  private GitHubHttp.Response get(long installationId, URI uri) {
    return send(installationId, "GET", uri, null);
  }

  // §6.2: a 401/403 may only mean the cached token is stale (died early, or predates new
  // permissions); only a renewed token that is also refused means the installation is revoked.
  // A 404 gets the same one retry: a token minted before a repo joined the installation does not
  // see it. GitHub checks the token before acting, so even a POST cannot be created twice.
  private GitHubHttp.Response send(long installationId, String method, URI uri, String body) {
    Consumer<HttpHeaders> onAnswer = headers -> recordRateLimit(installationId, headers);
    InstallationToken token = tokens.get(installationId);
    InstallationToken renewed;
    try {
      return sendOnce(method, uri, token.value(), body, onAnswer);
    } catch (ReviewFailureException e) {
      if (!mayBeStaleToken(e)) {
        throw e;
      }
      // Only a 401 proves the token dead; after a 403/404 it still works for everything else.
      renewed =
          GitHubHttp.hasStatus(e, 401)
              ? tokens.replaceRejected(installationId, token)
              : tokens.renewSuspect(installationId, token);
    }
    return sendOnce(method, uri, renewed.value(), body, onAnswer);
  }

  // §7.1 12c: once a POST may have reached GitHub, a lost answer leaves unknown whether the review
  // exists. Only a refused or never-connected request is known to have created nothing.
  private GitHubHttp.Response sendOnce(
      String method, URI uri, String bearer, String body, Consumer<HttpHeaders> onAnswer) {
    try {
      return http.send(method, uri, bearer, body, onAnswer);
    } catch (ReviewFailureException e) {
      if ("POST".equals(method) && mayHaveArrived(e)) {
        throw new TransientReviewException(
            FailureClass.AMBIGUOUS_POST,
            "GitHub " + method + " sent, answer lost",
            e.getCause(),
            e.providerError().orElse(null));
      }
      throw e;
    }
  }

  private static boolean mayHaveArrived(ReviewFailureException e) {
    return e.providerError()
        .filter(error -> error.status() == ProviderError.NO_RESPONSE)
        .map(error -> !(error.cause() instanceof ConnectException
            || error.cause() instanceof HttpConnectTimeoutException))
        .orElse(false);
  }

  private static boolean mayBeStaleToken(ReviewFailureException e) {
    return e.failureClass() == FailureClass.INSTALLATION_REVOKED
        || e.failureClass() == FailureClass.PR_NOT_FOUND;
  }

  /** Follows {@code rel="next"} to the last page: a partial list is a silently wrong answer. */
  private void forEachListed(long installationId, String path, Consumer<JsonNode> onItem) {
    URI page = http.uri(path + "?per_page=" + PAGE_SIZE);
    int pages = 0;
    while (page != null) {
      if (++pages > MAX_PAGES) {
        throw new TerminalReviewException(
            FailureClass.UNCLASSIFIED, "GitHub listing exceeds " + MAX_PAGES + " pages");
      }
      GitHubHttp.Response response = get(installationId, page);
      GitHubJson.array(response.body()).forEach(onItem);
      page = nextPage(response.headers());
    }
  }

  private URI nextPage(HttpHeaders headers) {
    Matcher link = LINK_VALUE.matcher(String.join(",", headers.allValues("link")));
    while (link.find()) {
      if (isNext(link.group(2))) {
        return onOwnOrigin(link.group(1));
      }
    }
    return null;
  }

  private static boolean isNext(String params) {
    Matcher rel = REL.matcher(params);
    while (rel.find()) {
      String types = rel.group(1) != null ? rel.group(1) : rel.group(2);
      for (String type : types.trim().split("\\s+")) {
        if (type.equalsIgnoreCase("next")) {
          return true;
        }
      }
    }
    return false;
  }

  private URI onOwnOrigin(String link) {
    return parseUri(link)
        .filter(http::isOwnOrigin)
        .orElseThrow(
            () ->
                new TerminalReviewException(
                    FailureClass.UNCLASSIFIED, "GitHub next-page link is not on our GitHub host"));
  }

  private void recordRateLimit(long installationId, HttpHeaders headers) {
    headers
        .firstValue("x-ratelimit-remaining")
        .flatMap(GitHubClient::parseLong)
        .ifPresent(remaining -> metrics.rateLimitRemaining(installationId, remaining));
  }

  private static Optional<Long> parseLong(String value) {
    try {
      return Optional.of(Long.parseLong(value.trim()));
    } catch (NumberFormatException e) {
      return Optional.empty();
    }
  }

  private static Optional<URI> parseUri(String value) {
    try {
      return Optional.of(URI.create(value));
    } catch (IllegalArgumentException e) {
      return Optional.empty();
    }
  }

  private static String pullPath(PrKey pr) {
    return "/repos/" + pr.repoFullName() + "/pulls/" + pr.prNumber();
  }

  private static String pathSegment(String value) {
    return URLEncoder.encode(value, StandardCharsets.UTF_8).replace("+", "%20");
  }
}
