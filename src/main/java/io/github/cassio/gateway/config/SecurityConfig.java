package io.github.cassio.gateway.config;

import org.springframework.cloud.gateway.filter.ratelimit.KeyResolver;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Primary;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.server.reactive.ServerHttpRequest;
import org.springframework.security.config.Customizer;
import org.springframework.security.config.annotation.web.reactive.EnableWebFluxSecurity;
import org.springframework.security.config.web.server.ServerHttpSecurity;
import org.springframework.security.web.server.SecurityWebFilterChain;
import reactor.core.publisher.Mono;

@Configuration
@EnableWebFluxSecurity
public class SecurityConfig {

    private static final String FORWARDED_CLIENT_HEADER = "X-Forwarded-For";

    @Bean
    public SecurityWebFilterChain securityWebFilterChain(ServerHttpSecurity http) {
        return http
                .csrf(ServerHttpSecurity.CsrfSpec::disable)
                .authorizeExchange(exchanges -> exchanges
                        .pathMatchers("/flags/internal/**").denyAll()
                        .pathMatchers("/auth/register").permitAll()
                        .pathMatchers("/oauth2/token", "/oauth2/revoke").permitAll()
                        .pathMatchers(HttpMethod.POST, "/invites/info").permitAll()
                        .pathMatchers("/swagger-ui/**", "/swagger-ui.html", "/actuator/health", "/actuator/prometheus").permitAll()
                        .anyExchange().authenticated())
                .oauth2ResourceServer(oauth2 -> oauth2.jwt(Customizer.withDefaults()))
                .build();
    }

    @Bean
    @Primary
    KeyResolver authorizationHeaderKeyResolver() {
        return exchange -> Mono.justOrEmpty(
                exchange.getRequest().getHeaders().getFirst(HttpHeaders.AUTHORIZATION)
        ).switchIfEmpty(
                clientIpKeyResolver().resolve(exchange)
        );
    }

    @Bean
    KeyResolver credentialAndClientKeyResolver() {
        return exchange -> authorizationHeaderKeyResolver().resolve(exchange)
                .map(credential -> credential + "|" + forwardedClient(exchange.getRequest()));
    }

    @Bean
    KeyResolver clientIpKeyResolver() {
        return exchange -> Mono.justOrEmpty(exchange.getRequest().getRemoteAddress())
                .map(address -> address.getAddress().getHostAddress())
                .defaultIfEmpty("anonymous");
    }

    private static String forwardedClient(ServerHttpRequest request) {
        var client = request.getHeaders().getFirst(FORWARDED_CLIENT_HEADER);
        return client == null ? "" : client;
    }
}
