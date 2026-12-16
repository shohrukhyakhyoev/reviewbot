package dev.reviewbot.shared.pipeline;

import dev.reviewbot.shared.failure.FailureClass;
import dev.reviewbot.shared.failure.TerminalReviewException;

/**
 * The record's bytes cannot become a standard DLQ envelope (§10.2). Terminal, so a caller that
 * classifies it dead-letters at once, and {@link UnhandledFiling} then files the record RAW.
 */
public class UnbuildableHopException extends TerminalReviewException {

  private static final long serialVersionUID = 1L;

  public UnbuildableHopException(String message, Throwable cause) {
    super(FailureClass.UNCLASSIFIED, message, cause);
  }
}
