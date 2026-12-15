package io.github.guilhermedosantoss.sagacommerce.messaging.observability;

import static org.assertj.core.api.Assertions.assertThat;

import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import io.micrometer.observation.Observation;
import java.util.List;
import org.apache.kafka.common.TopicPartition;
import org.junit.jupiter.api.Test;
import org.springframework.http.server.observation.ServerRequestObservationContext;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;

class ObservabilityComponentsTest {

    private final ActuatorObservationFilter filter = new ActuatorObservationFilter();

    @Test
    void actuatorRequestsAreNotObservedButTheApiIs() {
        assertThat(filter.test("http.server.requests", request("/actuator/prometheus")))
                .isFalse();
        assertThat(filter.test("http.server.requests", request("/actuator/health/readiness")))
                .isFalse();
        assertThat(filter.test("http.server.requests", request("/actuator"))).isFalse();
        assertThat(filter.test("http.server.requests", request("/api/v1/orders")))
                .isTrue();
        assertThat(filter.test("http.server.requests", request("/actuatorish"))).isTrue();
        assertThat(filter.test("saga.step", new Observation.Context())).isTrue();
    }

    /** A-F7: a raw URI that starts with /actuator but is dispatched to the API stays observed. */
    @Test
    void theFilterLooksAtTheDispatchedPathNotTheRawUri() {
        MockHttpServletRequest evasive = new MockHttpServletRequest("GET", "/actuator/..;/api/v1/orders/1");
        evasive.setServletPath("/api/v1/orders/1");
        MockHttpServletRequest scrape = new MockHttpServletRequest("GET", "/actuator/prometheus");
        scrape.setServletPath("/actuator/prometheus");

        assertThat(filter.test(
                        "http.server.requests",
                        new ServerRequestObservationContext(evasive, new MockHttpServletResponse())))
                .isTrue();
        assertThat(filter.test(
                        "http.server.requests",
                        new ServerRequestObservationContext(scrape, new MockHttpServletResponse())))
                .isFalse();
    }

    private static ServerRequestObservationContext request(String uri) {
        MockHttpServletRequest request = new MockHttpServletRequest("GET", uri);
        return new ServerRequestObservationContext(request, new MockHttpServletResponse());
    }

    @Test
    void rebalancesAreCountedByKindOnly() {
        SimpleMeterRegistry meters = new SimpleMeterRegistry();
        KafkaRebalanceMetrics rebalances = new KafkaRebalanceMetrics(meters);
        List<TopicPartition> partitions = List.of(new TopicPartition("orders.created", 0));

        rebalances.onPartitionsAssigned(null, partitions);
        rebalances.onPartitionsAssigned(null, List.of()); // empty assignments are not rebalances of this consumer
        rebalances.onPartitionsRevokedAfterCommit(null, partitions);
        rebalances.onPartitionsLost(null, partitions);

        assertThat(meters.get("saga.kafka.rebalances")
                        .tag("event", "assigned")
                        .counter()
                        .count())
                .isEqualTo(1.0);
        assertThat(meters.get("saga.kafka.rebalances")
                        .tag("event", "revoked")
                        .counter()
                        .count())
                .isEqualTo(1.0);
        assertThat(meters.get("saga.kafka.rebalances")
                        .tag("event", "lost")
                        .counter()
                        .count())
                .isEqualTo(1.0);
    }
}
