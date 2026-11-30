package dev.reviewbot.shared.redis;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.ServerSocket;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;

import org.testcontainers.containers.GenericContainer;

/**
 * A TCP proxy in front of Redis. Once armed, it reacts exactly once: to the nth occurrence of a
 * command. The connection that sends it hangs or is cut; every other connection keeps working.
 */
final class StallingProxy implements AutoCloseable {

  /** Matches whatever command comes first. */
  static final String ANY_COMMAND = "";

  enum Reaction {
    HANG,
    CUT
  }

  private final GenericContainer<?> redis;
  private final Reaction reaction;
  private final String command;
  private final int occurrence;
  private final ServerSocket server;
  private final AtomicInteger seen = new AtomicInteger();
  private final AtomicBoolean armed = new AtomicBoolean();
  private final AtomicBoolean reacted = new AtomicBoolean();

  StallingProxy(GenericContainer<?> redis, Reaction reaction, String command, int occurrence)
      throws IOException {
    this.redis = redis;
    this.reaction = reaction;
    this.command = command;
    this.occurrence = occurrence;
    this.server = new ServerSocket(0);
  }

  String url() {
    return "redis://localhost:" + server.getLocalPort();
  }

  void start() {
    Thread.ofVirtual().start(this::acceptAll);
  }

  void arm() {
    seen.set(0);
    armed.set(true);
  }

  boolean hasReacted() {
    return reacted.get();
  }

  private void acceptAll() {
    while (!server.isClosed()) {
      try {
        Socket client = server.accept();
        Socket target = new Socket(redis.getHost(), redis.getFirstMappedPort());
        AtomicBoolean hanging = new AtomicBoolean();
        Thread.ofVirtual().start(() -> pump(client, target, hanging, true));
        Thread.ofVirtual().start(() -> pump(target, client, hanging, false));
      } catch (IOException e) {
        return;
      }
    }
  }

  private void pump(Socket from, Socket to, AtomicBoolean hanging, boolean toRedis) {
    byte[] buffer = new byte[8192];
    try {
      InputStream in = from.getInputStream();
      OutputStream out = to.getOutputStream();
      for (int read; (read = in.read(buffer)) >= 0; ) {
        if (toRedis && armed.get() && reachesTheOccurrence(buffer, read)) {
          armed.set(false);
          reacted.set(true);
          if (reaction == Reaction.CUT) {
            from.close();
            to.close();
            return;
          }
          hanging.set(true);
        }
        if (!hanging.get()) {
          out.write(buffer, 0, read);
          out.flush();
        }
      }
    } catch (IOException e) {
      // The test is over.
    }
  }

  private boolean reachesTheOccurrence(byte[] buffer, int read) {
    String text = new String(buffer, 0, read, StandardCharsets.ISO_8859_1);
    int count = command.isEmpty() ? 1 : text.split(command, -1).length - 1;
    return count > 0 && seen.addAndGet(count) >= occurrence;
  }

  @Override
  public void close() throws IOException {
    server.close();
  }
}
