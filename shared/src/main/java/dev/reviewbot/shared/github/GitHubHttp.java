package dev.reviewbot.shared.github;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpHeaders;
import java.net.http.HttpRequest;
import java.net.http.HttpRequest.BodyPublishers;
import java.net.http.HttpResponse;
import java.net.http.HttpResponse.BodyHandlers;
import java.net.http.HttpTimeoutException;
import java.time.Clock;
import java.time.Duration;
import java.util.HashMap;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.function.Consumer;

import dev.reviewbot.shared.failure.FailureClass;
import dev.reviewbot.shared.failure.ProviderError;
import dev.reviewbot.shared.failure.ProviderError.Provider;
import dev.reviewbot.shared.failure.ProviderErrorClassifier;
import dev.reviewbot.shared.failure.ReviewFailureException;
import dev.reviewbot.shared.failure.TerminalReviewException;
import dev.reviewbot.shared.provider.CallDecorator;

/** One HTTP request to GitHub through the {@link CallDecorator}; non-2xx leaves classified. */
final class GitHubHttp {

  record Response(int status, HttpHeaders headers, String body) {}

  static final String API_VERSION = "2022-11-28";

  private final HttpClient client;
  private final URI base;
  private final Duration responseDeadline;
  private final CallDecorator decorator;
  private final Clock clock;

  GitHubHttp(
      String baseUrl,
      Duration connectTimeout,
      Duration readTimeout,
      CallDecorator decorator,
      Clock clock) {
    this.base = URI.create(withoutTrailingSlash(baseUrl));
    // The JDK starts the request timer before connecting, so the read budget starts after connect.
    this.responseDeadline = connectTimeout.plus(readTimeout);
    this.decorator = decorator;
    this.clock = clock;
    this.client =
        HttpClient.newBuilder()
            .connectTimeout(connectTimeout)
            // A redirect could carry the bearer token to another host; 3xx is reported instead.
            .followRedirects(HttpClient.Redirect.NEVER)
            .version(HttpClient.Version.HTTP_1_1)
            .build();
  }

  URI uri(String path) {
    return URI.create(base + path);
  }

  /** Pagination links come from the response; the token may only follow them to our own host. */
  boolean isOwnOrigin(URI uri) {
    return base.getScheme() != null
        && base.getScheme().equalsIgnoreCase(uri.getScheme())
        && base.getHost() != null
        && base.getHost().equalsIgnoreCase(uri.getHost())
        && port(base) == port(uri);
  }

  private static int port(URI uri) {
    if (uri.getPort() != -1) {
      return uri.getPort();
    }
    return "http".equals(uri.getScheme().toLowerCase(Locale.ROOT)) ? 80 : 443;
  }

  /** {@code jsonBody} is null for a request without a body. */
  Response send(
      String method, URI uri, String bearer, String jsonBody, Consumer<HttpHeaders> onAnswer) {
    HttpRequest request = request(method, uri, bearer, jsonBody);
    return decorator.call(() -> exchange(request, onAnswer));
  }

  void close() {
    client.close();
  }

  static boolean hasStatus(ReviewFailureException e, int status) {
    return e.providerError().map(ProviderError::status).orElse(ProviderError.NO_RESPONSE) == status;
  }

  private HttpRequest request(String method, URI uri, String bearer, String jsonBody) {
    HttpRequest.Builder builder =
        HttpRequest.newBuilder(uri)
            .timeout(responseDeadline)
            .header("Accept", "application/vnd.github+json")
            .header("X-GitHub-Api-Version", API_VERSION)
            .header("User-Agent", "reviewbot")
            .header("Authorization", "Bearer " + bearer);
    if (jsonBody == null) {
      return builder.method(method, BodyPublishers.noBody()).build();
    }
    return builder
        .header("Content-Type", "application/json")
        .method(method, BodyPublishers.ofString(jsonBody))
        .build();
  }

  private Response exchange(HttpRequest request, Consumer<HttpHeaders> onAnswer) {
    HttpResponse<String> response = sendOrClassify(request);
    onAnswer.accept(response.headers());
    int status = response.statusCode();
    if (status >= 200 && status < 300) {
      return new Response(status, response.headers(), response.body());
    }
    ProviderError error =
        ProviderError.http(Provider.GITHUB, status, firstValues(response.headers()), response.body());
    if (status < 400) {
      throw new TerminalReviewException(
          FailureClass.UNCLASSIFIED, "GitHub answered " + status + " (redirects are not followed)", null, error);
    }
    throw classified(error);
  }

  // HttpRequest.timeout bounds only the wait for headers; a body that stalls after them would
  // block forever. The deadline bounds the whole exchange, body included (§12).
  private HttpResponse<String> sendOrClassify(HttpRequest request) {
    CompletableFuture<HttpResponse<String>> pending =
        client.sendAsync(request, BodyHandlers.ofString());
    try {
      return pending.get(responseDeadline.toMillis(), TimeUnit.MILLISECONDS);
    } catch (TimeoutException e) {
      pending.cancel(true);
      throw noResponse(new HttpTimeoutException("GitHub answer not complete within " + responseDeadline));
    } catch (InterruptedException e) {
      pending.cancel(true);
      Thread.currentThread().interrupt();
      throw noResponse(e);
    } catch (ExecutionException e) {
      throw failedSend(e.getCause());
    }
  }

  private RuntimeException failedSend(Throwable cause) {
    if (cause instanceof CompletionException wrapped && wrapped.getCause() != null) {
      return failedSend(wrapped.getCause());
    }
    if (cause instanceof IOException io) {
      return noResponse(io);
    }
    if (cause instanceof RuntimeException unchecked) {
      return unchecked;
    }
    if (cause instanceof Error error) {
      throw error;
    }
    return new IllegalStateException(cause);
  }

  private ReviewFailureException noResponse(Throwable cause) {
    return classified(ProviderError.noResponse(Provider.GITHUB, cause));
  }

  private ReviewFailureException classified(ProviderError error) {
    return ProviderErrorClassifier.toException(error, clock.instant());
  }

  private static String withoutTrailingSlash(String url) {
    return url.endsWith("/") ? url.substring(0, url.length() - 1) : url;
  }

  private static Map<String, String> firstValues(HttpHeaders headers) {
    Map<String, String> first = new HashMap<>();
    headers.map().forEach((name, values) -> first.put(name, values.isEmpty() ? "" : values.get(0)));
    return first;
  }
}
