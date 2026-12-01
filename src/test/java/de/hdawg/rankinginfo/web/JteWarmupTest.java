package de.hdawg.rankinginfo.web;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Executor;

import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.mock.env.MockEnvironment;

class JteWarmupTest {

  private final List<Runnable> submittedTasks = new ArrayList<>();
  private final Executor capturingExecutor = submittedTasks::add;
  private final List<String> requestedPaths = new ArrayList<>();

  private HttpServer server;

  @BeforeEach
  void startServer() throws IOException {
    server = HttpServer.create(new InetSocketAddress("localhost", 0), 0);
    server.createContext(
        "/",
        exchange -> {
          synchronized (requestedPaths) {
            requestedPaths.add(exchange.getRequestURI().getPath());
          }
          exchange.sendResponseHeaders(200, -1);
          exchange.close();
        });
    server.start();
  }

  @AfterEach
  void stopServer() {
    server.stop(0);
  }

  @Test
  @DisplayName("hands warmup to the executor instead of blocking the ready event")
  void submitsWarmupToExecutor() {
    var warmup = new JteWarmup(capturingExecutor);

    warmup.onApplicationEvent(readyEvent(String.valueOf(server.getAddress().getPort())));

    assertEquals(1, submittedTasks.size());
    assertTrue(requestedPaths.isEmpty(), "no warmup request may run on the event thread");
  }

  @Test
  @DisplayName("submitted task requests every warmup page")
  void submittedTaskRequestsAllPages() {
    var warmup = new JteWarmup(capturingExecutor);
    warmup.onApplicationEvent(readyEvent(String.valueOf(server.getAddress().getPort())));

    submittedTasks.getFirst().run();

    assertEquals(
        List.of(
            "/", "/listings", "/players", "/clubs", "/federations", "/status", "/help", "/about",
            "/privacy"),
        requestedPaths);
  }

  @Test
  @DisplayName("does nothing when the server port is unknown")
  void skipsWithoutServerPort() {
    var warmup = new JteWarmup(capturingExecutor);

    warmup.onApplicationEvent(readyEvent(null));

    assertTrue(submittedTasks.isEmpty());
  }

  @Test
  @DisplayName("keeps warming remaining pages when a request fails")
  void continuesAfterFailedRequest() {
    var failing = ConcurrentHashMap.<String>newKeySet();
    failing.add("/players");
    server.removeContext("/");
    server.createContext(
        "/",
        exchange -> {
          var path = exchange.getRequestURI().getPath();
          synchronized (requestedPaths) {
            requestedPaths.add(path);
          }
          exchange.sendResponseHeaders(failing.contains(path) ? 500 : 200, -1);
          exchange.close();
        });
    var warmup = new JteWarmup(capturingExecutor);
    warmup.onApplicationEvent(readyEvent(String.valueOf(server.getAddress().getPort())));

    submittedTasks.getFirst().run();

    assertEquals(9, requestedPaths.size());
  }

  private static ApplicationReadyEvent readyEvent(String port) {
    var environment = new MockEnvironment();
    if (port != null) {
      environment.setProperty("local.server.port", port);
    }
    var context = mock(ConfigurableApplicationContext.class);
    when(context.getEnvironment()).thenReturn(environment);
    return new ApplicationReadyEvent(
        new SpringApplication(), new String[0], context, Duration.ZERO);
  }
}
