package de.hdawg.rankinginfo.grpc;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;

import io.grpc.ManagedChannel;
import io.grpc.ManagedChannelBuilder;
import io.grpc.Metadata;
import io.grpc.health.v1.HealthCheckRequest;
import io.grpc.health.v1.HealthCheckResponse;
import io.grpc.health.v1.HealthGrpc;
import io.grpc.reflection.v1.ServerReflectionGrpc;
import io.grpc.reflection.v1.ServerReflectionRequest;
import io.grpc.reflection.v1.ServerReflectionResponse;
import io.grpc.reflection.v1.ServiceResponse;
import io.grpc.stub.MetadataUtils;
import io.grpc.stub.StreamObserver;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.SpringBootTest;

@SpringBootTest
class GrpcServerSmokeTest {

  private static final int GRPC_TEST_PORT = 9095;

  private ManagedChannel channel;

  @BeforeEach
  void setUp() {
    channel = ManagedChannelBuilder.forAddress("localhost", GRPC_TEST_PORT).usePlaintext().build();
  }

  @AfterEach
  void tearDown() {
    channel.shutdownNow();
  }

  @Test
  @DisplayName("health check succeeds without an API token")
  void healthCheckSucceedsWithoutToken() {
    var stub = HealthGrpc.newBlockingStub(channel);

    var response = stub.check(HealthCheckRequest.newBuilder().build());

    assertEquals(HealthCheckResponse.ServingStatus.SERVING, response.getStatus());
  }

  @Test
  @DisplayName("health check succeeds even with a bad API token (allow-list bypass)")
  void healthCheckSucceedsEvenWithBadToken() {
    // RankingService doesn't exist yet (Task 8); this test intentionally targets the
    // reflection service's own descriptor RPC instead, which IS on the public-services
    // allow-list, to only prove the server + interceptor wiring is live before any
    // business service exists. Replace with a real business-service call in Task 8's tests.
    var stub = HealthGrpc.newBlockingStub(channel);
    var metadata = new Metadata();
    metadata.put(GrpcAuthInterceptor.AUTHORIZATION_KEY, "Bearer wrong-token");
    var stubWithBadAuth =
        stub.withInterceptors(MetadataUtils.newAttachHeadersInterceptor(metadata));

    // Health is public, so even a bad token must still succeed here — this proves the
    // allow-list bypass, not rejection. A true 401 case is exercised once Task 8 adds a
    // business RPC.
    var response = stubWithBadAuth.check(HealthCheckRequest.newBuilder().build());
    assertEquals(HealthCheckResponse.ServingStatus.SERVING, response.getStatus());
  }

  @Test
  @DisplayName("reflection lists the business services without an API token")
  void reflectionListsServicesWithoutToken() throws Exception {
    var result = new CompletableFuture<List<String>>();
    var stub = ServerReflectionGrpc.newStub(channel);

    var requests =
        stub.serverReflectionInfo(
            new StreamObserver<ServerReflectionResponse>() {
              @Override
              public void onNext(ServerReflectionResponse response) {
                result.complete(
                    response.getListServicesResponse().getServiceList().stream()
                        .map(ServiceResponse::getName)
                        .toList());
              }

              @Override
              public void onError(Throwable t) {
                result.completeExceptionally(t);
              }

              @Override
              public void onCompleted() {
                // The single response is handled in onNext.
              }
            });
    requests.onNext(ServerReflectionRequest.newBuilder().setListServices("").build());
    requests.onCompleted();

    var services = result.get(10, TimeUnit.SECONDS);
    assertTrue(services.contains("rankinginfo.v1.RankingService"), services::toString);
    assertTrue(services.contains("rankinginfo.v1.PlayerService"), services::toString);
    assertTrue(services.contains("rankinginfo.v1.ClubService"), services::toString);
  }
}
