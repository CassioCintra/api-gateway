package io.github.cassio.gateway.config;

import io.micrometer.observation.ObservationPredicate;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.server.reactive.observation.ServerRequestObservationContext;

@Configuration
public class ObservationConfig {

    @Bean
    ObservationPredicate skipMonitoringRequests() {
        return (name, context) -> !(context instanceof ServerRequestObservationContext server
                && server.getCarrier().getPath().pathWithinApplication().value().startsWith("/actuator/"));
    }

    @Bean
    ObservationPredicate skipSecurityOutsideRequests() {
        return (name, context) -> !(name.startsWith("spring.security.") && context.getParentObservation() == null);
    }
}
