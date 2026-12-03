package dev.reviewbot.shared.anthropic;

/** What the model answered. {@code toString} shows the size only: the text can quote the diff (S-4). */
record Completion(String text, String stopReason) {

  @Override
  public String toString() {
    return "Completion[chars=" + text.length() + ", stopReason=" + stopReason + "]";
  }
}
