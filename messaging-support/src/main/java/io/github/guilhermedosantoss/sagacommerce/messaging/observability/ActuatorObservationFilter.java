package io.github.guilhermedosantoss.sagacommerce.messaging.observability;

import io.micrometer.observation.Observation;
import io.micrometer.observation.ObservationPredicate;
import org.springframework.http.server.observation.ServerRequestObservationContext;

/**
 * Skips observations of actuator requests: Prometheus scrapes and health probes hit them every few seconds and would
 * fill the trace backend with single-span traces that say nothing about the saga. Business endpoints are observed.
 */
public final class ActuatorObservationFilter implements ObservationPredicate {

    private static final String ACTUATOR = "/actuator";

    @Override
    public boolean test(String name, Observation.Context context) {
        if (context instanceof ServerRequestObservationContext request) {
            var servletRequest = request.getCarrier();
            String uri = servletRequest == null ? null : servletRequest.getRequestURI();
            return uri == null || !(uri.equals(ACTUATOR) || uri.startsWith(ACTUATOR + "/"));
        }
        return true;
    }
}
