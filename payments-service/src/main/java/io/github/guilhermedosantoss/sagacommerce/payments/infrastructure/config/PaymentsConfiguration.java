package io.github.guilhermedosantoss.sagacommerce.payments.infrastructure.config;

import io.github.guilhermedosantoss.sagacommerce.messaging.envelope.EnvelopeReader;
import io.github.guilhermedosantoss.sagacommerce.messaging.envelope.EnvelopeSerializer;
import io.github.guilhermedosantoss.sagacommerce.messaging.outbox.OutboxWriter;
import io.github.guilhermedosantoss.sagacommerce.messaging.support.UuidV7Generator;
import io.github.guilhermedosantoss.sagacommerce.messaging.tracing.MessageTracing;
import io.github.guilhermedosantoss.sagacommerce.payments.application.port.out.IdGenerator;
import io.github.guilhermedosantoss.sagacommerce.payments.application.port.out.PaymentAttemptLog;
import io.github.guilhermedosantoss.sagacommerce.payments.application.port.out.PaymentDiagnostics;
import io.github.guilhermedosantoss.sagacommerce.payments.application.port.out.PaymentEventOutbox;
import io.github.guilhermedosantoss.sagacommerce.payments.application.port.out.PaymentProviderPort;
import io.github.guilhermedosantoss.sagacommerce.payments.application.port.out.PaymentRepository;
import io.github.guilhermedosantoss.sagacommerce.payments.application.port.out.PaymentViews;
import io.github.guilhermedosantoss.sagacommerce.payments.application.port.out.ProcessedEvents;
import io.github.guilhermedosantoss.sagacommerce.payments.application.usecase.PaymentAttemptTransactions;
import io.github.guilhermedosantoss.sagacommerce.payments.application.usecase.PaymentQueries;
import io.github.guilhermedosantoss.sagacommerce.payments.application.usecase.ProcessPaymentsUseCase;
import io.github.guilhermedosantoss.sagacommerce.payments.application.usecase.ReconcilePaymentsUseCase;
import io.github.guilhermedosantoss.sagacommerce.payments.application.usecase.RequestPaymentUseCase;
import io.github.guilhermedosantoss.sagacommerce.payments.application.usecase.UnknownRetryPolicy;
import io.github.guilhermedosantoss.sagacommerce.payments.infrastructure.messaging.OutboxPaymentEventPublisher;
import io.github.guilhermedosantoss.sagacommerce.payments.infrastructure.persistence.JdbcPaymentTraceContexts;
import io.github.guilhermedosantoss.sagacommerce.payments.infrastructure.provider.MonitoredProviderAnomalies;
import io.github.guilhermedosantoss.sagacommerce.payments.infrastructure.provider.ObservedPaymentProvider;
import io.github.guilhermedosantoss.sagacommerce.payments.infrastructure.provider.SimulatedPaymentProvider;
import io.github.guilhermedosantoss.sagacommerce.payments.infrastructure.provider.SimulatorSettings;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.observation.ObservationRegistry;
import java.time.Clock;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.env.Environment;
import org.springframework.core.env.Profiles;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.transaction.PlatformTransactionManager;
import tools.jackson.databind.json.JsonMapper;

/** Wires the application layer: use cases are plain classes declared here (ADR-002). */
@Configuration(proxyBeanMethods = false)
@EnableConfigurationProperties({PaymentsProperties.class, SimulatorSettings.class})
class PaymentsConfiguration {

    /** Microseconds: the precision of MySQL DATETIME(6). */
    @Bean
    Clock clock() {
        return new MicrosecondClock(Clock.systemUTC());
    }

    @Bean
    UuidV7Generator uuidV7Generator(Clock clock) {
        return new UuidV7Generator(clock);
    }

    @Bean
    IdGenerator idGenerator(UuidV7Generator uuids) {
        return uuids::next;
    }

    @Bean
    EnvelopeReader envelopeReader() {
        return new EnvelopeReader();
    }

    /** Dedicated mapper: the event wire format must not change when the web JSON settings change. */
    @Bean
    PaymentEventOutbox paymentEventOutbox(OutboxWriter writer, IdGenerator ids) {
        return new OutboxPaymentEventPublisher(
                writer, new EnvelopeSerializer(JsonMapper.builder().build()), ids);
    }

    @Bean
    PaymentProviderPort paymentProvider(
            JdbcClient jdbc,
            PlatformTransactionManager transactionManager,
            SimulatorSettings settings,
            Clock clock,
            Environment environment,
            ObjectProvider<ObservationRegistry> observations) {
        requireScenariosOnlyInDemoOrTest(settings, environment);
        // every call is a span and a timer (ADR-010); the simulator itself knows nothing about telemetry
        return new ObservedPaymentProvider(
                new SimulatedPaymentProvider(jdbc, transactionManager, settings, clock),
                observations.getIfAvailable(() -> ObservationRegistry.NOOP));
    }

    /**
     * Decision D11: fault injection exists only in the demo and test profiles. Enabling it any other way (for
     * example an environment variable left behind) stops the startup instead of silently changing payment outcomes.
     */
    static void requireScenariosOnlyInDemoOrTest(SimulatorSettings settings, Environment environment) {
        if (settings.scenariosEnabled() && !environment.acceptsProfiles(Profiles.of("demo | test"))) {
            throw new IllegalStateException(
                    "saga.payments.simulator.scenarios-enabled=true requires the demo or test profile");
        }
    }

    @Bean
    UnknownRetryPolicy unknownRetryPolicy(PaymentsProperties properties) {
        PaymentsProperties.Unknown unknown = properties.unknown();
        return new UnknownRetryPolicy(unknown.initialDelay(), unknown.maxDelay(), unknown.manualReviewAfter());
    }

    @Bean
    RequestPaymentUseCase requestPaymentUseCase(
            ProcessedEvents inbox, PaymentRepository payments, IdGenerator ids, Clock clock) {
        return new RequestPaymentUseCase(inbox, payments, ids, clock);
    }

    @Bean
    PaymentAttemptTransactions paymentAttemptTransactions(
            PaymentRepository payments,
            PaymentAttemptLog attempts,
            PaymentEventOutbox outbox,
            UnknownRetryPolicy retry) {
        return new PaymentAttemptTransactions(payments, attempts, outbox, retry);
    }

    @Bean
    ProcessPaymentsUseCase processPaymentsUseCase(
            PaymentAttemptTransactions transactions,
            PaymentProviderPort provider,
            Clock clock,
            MessageTracing tracing,
            JdbcPaymentTraceContexts traceContexts,
            MeterRegistry meters) {
        return new ProcessPaymentsUseCase(
                transactions,
                provider,
                clock,
                new TracedPaymentAttempts(tracing, traceContexts::of),
                new MonitoredProviderAnomalies(meters));
    }

    @Bean
    PaymentQueries paymentQueries(PaymentViews views) {
        return new PaymentQueries(views);
    }

    @Bean
    ReconcilePaymentsUseCase reconcilePaymentsUseCase(
            PaymentDiagnostics diagnostics, PaymentProviderPort provider, Clock clock, PaymentsProperties properties) {
        PaymentsProperties.Reconciliation reconciliation = properties.reconciliation();
        return new ReconcilePaymentsUseCase(
                diagnostics,
                provider,
                clock,
                reconciliation.overdueAfter(),
                reconciliation.checkWindow(),
                reconciliation.checkLimit(),
                reconciliation.settleLag(),
                reconciliation.checkBudget());
    }
}
