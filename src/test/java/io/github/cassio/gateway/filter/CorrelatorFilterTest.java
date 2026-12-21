package io.github.cassio.gateway.filter;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.provider.ValueSource;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.core.Ordered;
import org.springframework.mock.http.server.reactive.MockServerHttpRequest;
import org.springframework.mock.web.server.MockServerWebExchange;
import org.springframework.web.server.ServerWebExchange;
import org.springframework.web.server.WebFilterChain;
import reactor.core.publisher.Mono;

import static org.assertj.core.api.Assertions.assertThat;

class CorrelatorFilterTest {

    private final CorrelatorFilter filter = new CorrelatorFilter();

    @Test
    void shouldHaveHighestPrecedence() {
        assertThat(filter.getOrder()).isEqualTo(Ordered.HIGHEST_PRECEDENCE);
    }

    @Test
    @ExtendWith(OutputCaptureExtension.class)
    void shouldNotLogTheInviteToken(CapturedOutput output) {
        filter.filter(exchangeFor("/invites/secret-token/info"), ex -> Mono.empty()).block();

        assertThat(output)
                .contains("→ GET /invites/***/info", "← GET /invites/***/info")
                .doesNotContain("secret-token");
    }

    @Test
    void shouldGenerateCorrelatorWhenAbsentFromRequest() {
        MockServerWebExchange exchange = exchangeFor("/flags/test");
        WebFilterChain chain = ex -> Mono.empty();

        filter.filter(exchange, chain).block();

        String correlator = exchange.getResponse().getHeaders().getFirst(CorrelatorFilter.HEADER);
        assertThat(correlator).isNotBlank();
    }

    @Test
    void shouldPropagateCorrelatorWhenPresentInRequest() {
        String incoming = "existing-correlator-id";
        MockServerWebExchange exchange = exchangeFor("/flags/test", incoming);
        WebFilterChain chain = ex -> Mono.empty();

        filter.filter(exchange, chain).block();

        String correlator = exchange.getResponse().getHeaders().getFirst(CorrelatorFilter.HEADER);
        assertThat(correlator).isEqualTo(incoming);
    }

    @Test
    void shouldForwardCorrelatorToDownstreamRequest() {
        String incoming = "upstream-id";
        MockServerWebExchange exchange = exchangeFor("/flags/test", incoming);

        ServerWebExchange[] captured = new ServerWebExchange[1];
        WebFilterChain chain = ex -> {
            captured[0] = ex;
            return Mono.empty();
        };

        filter.filter(exchange, chain).block();

        assertThat(captured[0].getRequest().getHeaders().getFirst(CorrelatorFilter.HEADER))
                .isEqualTo(incoming);
    }

    @Test
    void shouldGenerateAndForwardCorrelatorToDownstreamWhenAbsent() {
        MockServerWebExchange exchange = exchangeFor("/flags/test");

        ServerWebExchange[] captured = new ServerWebExchange[1];
        WebFilterChain chain = ex -> {
            captured[0] = ex;
            return Mono.empty();
        };

        filter.filter(exchange, chain).block();

        String responseCorrelator = exchange.getResponse().getHeaders().getFirst(CorrelatorFilter.HEADER);
        String downstreamCorrelator = captured[0].getRequest().getHeaders().getFirst(CorrelatorFilter.HEADER);
        assertThat(downstreamCorrelator).isNotBlank().isEqualTo(responseCorrelator);
    }

    @Test
    @ExtendWith(OutputCaptureExtension.class)
    void shouldNotLogTheIdToken(CapturedOutput output) {
        var exchange = exchangeFor("/connect/logout?id_token_hint=header.payload.signature&client_id=bff-dashboard");

        filter.filter(exchange, ex -> Mono.empty()).block();

        assertThat(output).contains("client_id=bff-dashboard").doesNotContain("header.payload.signature");
    }

    @ParameterizedTest
    @ValueSource(strings = {"/actuator/health", "/actuator/prometheus"})
    @ExtendWith(OutputCaptureExtension.class)
    void shouldNotLogMonitoringRequests(String path, CapturedOutput output) {
        filter.filter(exchangeFor(path), ex -> Mono.empty()).block();

        assertThat(output).doesNotContain("/actuator/");
    }

    @Test
    void shouldReturnASingleCorrelatorWhenTheServiceAlsoSendsIt() {
        var exchange = exchangeFor("/flags/test", "trace-1");

        filter.filter(exchange, ex -> {
            ex.getResponse().getHeaders().add(CorrelatorFilter.HEADER, "trace-1");
            return ex.getResponse().setComplete();
        }).block();

        assertThat(exchange.getResponse().getHeaders().get(CorrelatorFilter.HEADER)).containsExactly("trace-1");
    }

    private static MockServerWebExchange exchangeFor(String uri) {
        return MockServerWebExchange.from(MockServerHttpRequest.get(uri).build());
    }

    private static MockServerWebExchange exchangeFor(String uri, String correlator) {
        return MockServerWebExchange.from(
                MockServerHttpRequest.get(uri).header(CorrelatorFilter.HEADER, correlator).build()
        );
    }
}
