package io.github.guilhermedosantoss.sagacommerce.ops;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;

/**
 * Gate before republishing: the consuming service must be ready again (its readiness includes the database), so a
 * replay does not send the event straight back into the failure that parked it.
 */
@FunctionalInterface
public interface ReadinessCheck {

    /** @throws IllegalStateException when the cause of the failure is not gone */
    void verify();

    static ReadinessCheck none() {
        return () -> {};
    }

    /** {@code GET <url>} must answer 200, e.g. {@code http://localhost:8082/actuator/health/readiness}. */
    static ReadinessCheck http(String url) {
        return () -> {
            HttpClient client = HttpClient.newBuilder()
                    .connectTimeout(Duration.ofSeconds(3))
                    .build();
            try {
                int status = client.send(
                                HttpRequest.newBuilder(URI.create(url))
                                        .timeout(Duration.ofSeconds(5))
                                        .build(),
                                HttpResponse.BodyHandlers.discarding())
                        .statusCode();
                if (status != 200) {
                    throw new IllegalStateException(url + " answered " + status + ": the service is not ready");
                }
            } catch (IOException ex) {
                // no answer is not a "yes": a frozen database often makes the readiness probe hang
                throw new IllegalStateException(url + " gave no answer: the service is not ready (" + ex + ")", ex);
            } catch (InterruptedException ex) {
                Thread.currentThread().interrupt();
                throw new IllegalStateException(ex);
            }
        };
    }
}
