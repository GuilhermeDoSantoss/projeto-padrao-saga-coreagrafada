package io.github.guilhermedosantoss.sagacommerce.messaging.observability;

import io.micrometer.observation.Observation;
import io.micrometer.observation.ObservationPredicate;
import org.springframework.http.server.observation.ServerRequestObservationContext;

/**
 * Skips observations of actuator requests: Prometheus scrapes and health probes hit them every few seconds and would
 * fill the trace backend with single-span traces that say nothing about the saga. Business endpoints are observed.
 * Actuator lives on the management port (PEND-F6-03); this filter keeps its requests out of the shared registry.
 */
public final class ActuatorObservationFilter implements ObservationPredicate {

    private static final String ACTUATOR = "/actuator";

    @Override
    public boolean test(String name, Observation.Context context) {
        if (context instanceof ServerRequestObservationContext request) {
            var servletRequest = request.getCarrier();
            if (servletRequest == null) {
                return true;
            }
            // the path the container normalized and dispatched, not the raw URI: "/actuator/..;/api/v1/orders/x"
            // reaches the API and must stay observed (final review, A-F7)
            String path = servletRequest.getServletPath();
            if (path == null || path.isEmpty()) {
                path = servletRequest.getRequestURI();
            }
            return path == null || !(path.equals(ACTUATOR) || path.startsWith(ACTUATOR + "/"));
        }
        return true;
    }
}
