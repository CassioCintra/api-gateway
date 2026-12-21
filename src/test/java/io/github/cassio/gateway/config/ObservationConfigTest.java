package io.github.cassio.gateway.config;

import io.micrometer.observation.Observation;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class ObservationConfigTest {

    final ObservationConfig config = new ObservationConfig();

    @Test
    void shouldSkipSecurityObservationsOutsideRequests() {
        assertThat(config.skipSecurityOutsideRequests().test("spring.security.filterchains", new Observation.Context())).isFalse();
    }

    @Test
    void shouldKeepSecurityObservationsInsideRequests() {
        var context = new Observation.Context();
        context.setParentObservation(Observation.NOOP);

        assertThat(config.skipSecurityOutsideRequests().test("spring.security.filterchains", context)).isTrue();
    }

    @Test
    void shouldKeepOtherRootObservations() {
        assertThat(config.skipSecurityOutsideRequests().test("spring.kafka.template", new Observation.Context())).isTrue();
    }
}
