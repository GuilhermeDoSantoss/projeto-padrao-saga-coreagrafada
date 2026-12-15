package io.github.guilhermedosantoss.sagacommerce.messaging.tracing;

import java.util.function.Supplier;

/** A span started by {@link MessageTracing}; tracing failures never escape to the business code. */
public interface TracedOperation {

    /** A span that is not recorded. */
    TracedOperation NOOP = new TracedOperation() {
        @Override
        public <T> T inScope(Supplier<T> work) {
            return work.get();
        }

        @Override
        public void fail(Throwable failure) {}

        @Override
        public void end() {}
    };

    /** Runs {@code work} with this span as the current span (log correlation, child spans, Kafka headers). */
    <T> T inScope(Supplier<T> work);

    /** Marks the span as failed. */
    void fail(Throwable failure);

    /** Ends the span; it is exported asynchronously, off the caller's thread. */
    void end();
}
