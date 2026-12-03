package dev.reviewbot.shared.anthropic;

import java.util.ArrayList;
import java.util.List;
import java.util.function.Supplier;

import dev.reviewbot.shared.provider.CallDecorator;

/** Stands in for E8's breaker: records whether each provider call returned or failed. */
final class RecordingDecorator implements CallDecorator {

  final List<String> results = new ArrayList<>();

  @Override
  public <T> T call(Supplier<T> providerCall) {
    try {
      T result = providerCall.get();
      results.add("returned");
      return result;
    } catch (RuntimeException e) {
      results.add("failed");
      throw e;
    }
  }
}
