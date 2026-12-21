package io.github.cassio.gateway.config;

import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.security.oauth2.jwt.Jwt;
import reactor.core.publisher.Mono;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.boot.micrometer.metrics.test.autoconfigure.AutoConfigureMetrics;
import org.springframework.boot.micrometer.tracing.test.autoconfigure.AutoConfigureTracing;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.security.oauth2.jwt.ReactiveJwtDecoder;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.reactive.server.WebTestClient;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.utility.DockerImageName;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.when;

@Testcontainers(disabledWithoutDocker = true)
@AutoConfigureMetrics
@AutoConfigureTracing
@SpringBootTest(
        webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
        properties = {
                "spring.cloud.gateway.server.webflux.httpclient.connect-timeout=100",
                "spring.cloud.gateway.server.webflux.httpclient.response-timeout=500ms"
        }
)
class SecurityConfigTest {

    @Container
    static final GenericContainer<?> REDIS = new GenericContainer<>(DockerImageName.parse("redis:7-alpine"))
            .withExposedPorts(6379);

    @Container
    static final GenericContainer<?> WIREMOCK = new GenericContainer<>(DockerImageName.parse("wiremock/wiremock:3.13.2-3"))
            .withExposedPorts(8080);

    @DynamicPropertySource
    static void configureProperties(DynamicPropertyRegistry registry) {
        registry.add("spring.data.redis.host", REDIS::getHost);
        registry.add("spring.data.redis.port", () -> REDIS.getMappedPort(6379));
        String wireMockUrl = wireMockUrl();
        registry.add("MS_AUTH_URI", () -> wireMockUrl);
        registry.add("MS_FEATURE_FLAGS_URI", () -> wireMockUrl);
        registry.add("MS_WORKSPACE_URI", () -> wireMockUrl);
        registry.add("MS_AUDIT_URI", () -> wireMockUrl);
    }

    @BeforeAll
    static void configureStubs() throws Exception {
        HttpClient.newHttpClient().send(
                HttpRequest.newBuilder()
                        .uri(URI.create(wireMockUrl() + "/__admin/mappings"))
                        .POST(HttpRequest.BodyPublishers.ofString(
                                """
                                {"request":{"method":"ANY","urlPattern":".*"},\
                                "response":{"status":200}}"""
                        ))
                        .header("Content-Type", "application/json")
                        .build(),
                HttpResponse.BodyHandlers.discarding()
        );
    }

    private static String wireMockUrl() {
        return "http://" + WIREMOCK.getHost() + ":" + WIREMOCK.getMappedPort(8080);
    }

    @LocalServerPort
    int port;

    @MockitoBean
    ReactiveJwtDecoder jwtDecoder;

    WebTestClient webTestClient;

    @BeforeEach
    void setUp() {
        webTestClient = WebTestClient.bindToServer()
                .baseUrl("http://localhost:" + port)
                .build();
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "/flags/",
            "/workspaces/",
            "/me/workspaces",
            "/invites/accept",
            "/auth/admin/clients",
            "/auth/users",
            "/oauth2/introspect",
            "/oauth2/authorize",
            "/login",
            "/default-ui.css",
            "/connect/logout",
            "/audit/"
    })
    void shouldRejectUnauthenticatedRequestsOnProtectedRoutes(String uri) {
        webTestClient.get()
                .uri(uri)
                .exchange()
                .expectStatus().isUnauthorized();
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "/auth/register",
            "/oauth2/token",
            "/oauth2/revoke"
    })
    void shouldPermitPublicEndpointsWithoutToken(String uri) {
        webTestClient.get()
                .uri(uri)
                .exchange()
                .expectStatus().isOk();
    }

    @Test
    void shouldShowAnInviteWithoutTokenOnlyWhenItsTokenComesInTheBody() {
        webTestClient.post()
                .uri("/invites/info")
                .exchange()
                .expectStatus().isOk();
        webTestClient.get()
                .uri("/invites/abc/info")
                .exchange()
                .expectStatus().isUnauthorized();
    }

    @Test
    void shouldPermitHealthCheckWithoutToken() {
        webTestClient.get()
                .uri("/actuator/health")
                .exchange()
                .expectStatus().isOk();
    }

    @Test
    @ExtendWith(OutputCaptureExtension.class)
    void shouldKeepTheTraceOfTheCallerUpToTheService(CapturedOutput output) throws Exception {
        var traceId = "4bf92f3577b34da6a3ce929d0e0e4736";

        webTestClient.post()
                .uri("/auth/register")
                .header("traceparent", "00-" + traceId + "-00f067aa0ba902b7-01")
                .exchange()
                .expectStatus().isOk();

        var received = HttpClient.newHttpClient().send(
                HttpRequest.newBuilder(URI.create(wireMockUrl() + "/__admin/requests?limit=50")).build(),
                HttpResponse.BodyHandlers.ofString()).body();
        assertThat(received).containsPattern("\"traceparent\"\\s*:\\s*\"00-" + traceId + "-");
        awaitLog(output, "[" + traceId + "] INFO  CorrelatorFilter - ← POST /auth/register");
        assertThat(output).contains("[" + traceId + "] INFO  CorrelatorFilter - → POST /auth/register");
    }

    @Test
    void shouldExposeMetricsWithoutToken() {
        webTestClient.get().uri("/actuator/health").exchange();
        webTestClient.get().uri("/flags/flags").exchange();

        var metrics = webTestClient.get()
                .uri("/actuator/prometheus")
                .exchange()
                .expectStatus().isOk()
                .expectBody(String.class)
                .returnResult()
                .getResponseBody();

        assertThat(metrics).contains("jvm_memory_used_bytes{application=\"gateway\"", "http_server_requests_seconds_bucket");
        assertThat(metrics).doesNotContain("uri=\"/actuator");
    }

    @Test
    void shouldPermitSwaggerUiWithoutToken() {
        webTestClient.get()
                .uri("/swagger-ui.html")
                .exchange()
                .expectStatus().is3xxRedirection();
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "/openapi/ms-auth.yaml",
            "/openapi/ms-feature-flags.yaml",
            "/openapi/ms-workspace-management.yaml",
            "/openapi/ms-audit.yaml"
    })
    void shouldRejectOpenApiSpecsWithoutToken(String uri) {
        webTestClient.get()
                .uri(uri)
                .exchange()
                .expectStatus().isUnauthorized();
    }

    @Test
    @ExtendWith(OutputCaptureExtension.class)
    void shouldLogRefusedRequests(CapturedOutput output) {
        webTestClient.get()
                .uri("/workspaces")
                .header("X-Correlator", "trace-refused")
                .exchange()
                .expectStatus().isUnauthorized()
                .expectHeader().valueEquals("X-Correlator", "trace-refused");

        assertThat(output).containsPattern("\\[trace-refused] .* ← GET /workspaces \\[Status:401");
    }

    @Test
    @ExtendWith(OutputCaptureExtension.class)
    void shouldLogTheStatusOfUnknownRoutes(CapturedOutput output) throws Exception {
        when(jwtDecoder.decode(anyString())).thenReturn(Mono.just(
                Jwt.withTokenValue("token").header("alg", "none").subject("user").build()));

        webTestClient.get()
                .uri("/unknown")
                .header("Authorization", "Bearer token")
                .exchange()
                .expectStatus().isNotFound();

        awaitLog(output, "← GET /unknown [Status:404");
    }

    private static void awaitLog(CapturedOutput output, String text) throws InterruptedException {
        var deadline = System.nanoTime() + Duration.ofSeconds(2).toNanos();
        while (!output.getOut().contains(text) && System.nanoTime() < deadline) {
            Thread.sleep(20);
        }
        assertThat(output.getOut()).contains(text);
    }
}
