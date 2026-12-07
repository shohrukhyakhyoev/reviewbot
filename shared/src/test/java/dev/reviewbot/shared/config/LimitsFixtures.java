package dev.reviewbot.shared.config;

import java.time.Duration;
import java.util.Map;

public final class LimitsFixtures {

  private LimitsFixtures() {}

  public static ReviewbotProperties.Limits defaults() {
    return withBudgets(150_000, Map.of());
  }

  public static ReviewbotProperties.Limits withBudgets(int defaultBudget, Map<String, Integer> perModel) {
    return new ReviewbotProperties.Limits(
        5,
        Duration.ofMinutes(10),
        Duration.ofMinutes(5),
        10_000,
        Duration.ofMinutes(5),
        4,
        defaultBudget,
        0.9,
        perModel);
  }
}
