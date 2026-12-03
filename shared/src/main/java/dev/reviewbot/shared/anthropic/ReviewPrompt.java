package dev.reviewbot.shared.anthropic;

/** The text of one review request. {@code toString} shows sizes only (S-4). */
public record ReviewPrompt(String system, String user) {

  @Override
  public String toString() {
    return "ReviewPrompt[systemChars=" + system.length() + ", userChars=" + user.length() + "]";
  }
}
