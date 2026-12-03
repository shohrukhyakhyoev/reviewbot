package dev.reviewbot.shared.github;

import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Supplier;

import dev.reviewbot.shared.provider.CallDecorator;

final class CountingDecorator implements CallDecorator {

  final AtomicInteger returned = new AtomicInteger();
  final AtomicInteger failed = new AtomicInteger();

  @Override
  public <T> T call(Supplier<T> providerCall) {
    try {
      T result = providerCall.get();
      returned.incrementAndGet();
      return result;
    } catch (RuntimeException e) {
      failed.incrementAndGet();
      throw e;
    }
  }

  int total() {
    return returned.get() + failed.get();
  }
}
