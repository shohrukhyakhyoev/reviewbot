package dev.reviewbot.shared.provider;

import java.util.function.Supplier;

/** Wraps every outgoing provider call; E8 supplies the circuit breaker. */
public interface CallDecorator {

  <T> T call(Supplier<T> providerCall);

  static CallDecorator none() {
    return new CallDecorator() {
      @Override
      public <T> T call(Supplier<T> providerCall) {
        return providerCall.get();
      }
    };
  }
}
