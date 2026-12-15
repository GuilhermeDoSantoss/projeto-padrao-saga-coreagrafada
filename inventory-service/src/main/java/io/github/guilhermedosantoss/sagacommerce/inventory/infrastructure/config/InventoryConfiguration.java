package io.github.guilhermedosantoss.sagacommerce.inventory.infrastructure.config;

import io.github.guilhermedosantoss.sagacommerce.inventory.application.port.out.IdGenerator;
import io.github.guilhermedosantoss.sagacommerce.inventory.application.port.out.InventoryDiagnostics;
import io.github.guilhermedosantoss.sagacommerce.inventory.application.port.out.InventoryEventOutbox;
import io.github.guilhermedosantoss.sagacommerce.inventory.application.port.out.InventoryViews;
import io.github.guilhermedosantoss.sagacommerce.inventory.application.port.out.ProcessedEvents;
import io.github.guilhermedosantoss.sagacommerce.inventory.application.port.out.ProductRepository;
import io.github.guilhermedosantoss.sagacommerce.inventory.application.port.out.StockAdjustmentStore;
import io.github.guilhermedosantoss.sagacommerce.inventory.application.port.out.StockLevelRepository;
import io.github.guilhermedosantoss.sagacommerce.inventory.application.port.out.StockReservationRepository;
import io.github.guilhermedosantoss.sagacommerce.inventory.application.usecase.AdjustStockUseCase;
import io.github.guilhermedosantoss.sagacommerce.inventory.application.usecase.CatalogQueries;
import io.github.guilhermedosantoss.sagacommerce.inventory.application.usecase.ConfirmStockReservationUseCase;
import io.github.guilhermedosantoss.sagacommerce.inventory.application.usecase.CreateProductUseCase;
import io.github.guilhermedosantoss.sagacommerce.inventory.application.usecase.ReconcileInventoryUseCase;
import io.github.guilhermedosantoss.sagacommerce.inventory.application.usecase.ReleaseStockReservationUseCase;
import io.github.guilhermedosantoss.sagacommerce.inventory.application.usecase.ReserveStockUseCase;
import io.github.guilhermedosantoss.sagacommerce.inventory.application.usecase.StockAdjustmentTransactions;
import io.github.guilhermedosantoss.sagacommerce.inventory.infrastructure.messaging.OutboxInventoryEventPublisher;
import io.github.guilhermedosantoss.sagacommerce.messaging.envelope.EnvelopeSerializer;
import io.github.guilhermedosantoss.sagacommerce.messaging.outbox.OutboxWriter;
import io.github.guilhermedosantoss.sagacommerce.messaging.support.UuidV7Generator;
import java.time.Clock;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import tools.jackson.databind.json.JsonMapper;

/**
 * Wires the application layer: use cases are plain classes, declared here instead of being annotated with
 * Spring stereotypes (ADR-002).
 */
@Configuration(proxyBeanMethods = false)
@EnableConfigurationProperties(InventoryProperties.class)
class InventoryConfiguration {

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

    /** Dedicated mapper: the event wire format must not change when the web JSON settings change. */
    @Bean
    InventoryEventOutbox inventoryEventOutbox(OutboxWriter writer, IdGenerator ids) {
        return new OutboxInventoryEventPublisher(
                writer, new EnvelopeSerializer(JsonMapper.builder().build()), ids);
    }

    @Bean
    CreateProductUseCase createProductUseCase(
            ProductRepository products, StockLevelRepository stockLevels, IdGenerator ids, Clock clock) {
        return new CreateProductUseCase(products, stockLevels, ids, clock);
    }

    @Bean
    CatalogQueries catalogQueries(InventoryViews views) {
        return new CatalogQueries(views);
    }

    @Bean
    StockAdjustmentTransactions stockAdjustmentTransactions(
            StockAdjustmentStore adjustments, StockLevelRepository stockLevels, IdGenerator ids, Clock clock) {
        return new StockAdjustmentTransactions(adjustments, stockLevels, ids, clock);
    }

    @Bean
    AdjustStockUseCase adjustStockUseCase(StockAdjustmentTransactions transactions) {
        return new AdjustStockUseCase(transactions);
    }

    @Bean
    ReserveStockUseCase reserveStockUseCase(
            ProcessedEvents inbox,
            ProductRepository products,
            StockLevelRepository stockLevels,
            StockReservationRepository reservations,
            InventoryEventOutbox outbox,
            IdGenerator ids,
            Clock clock) {
        return new ReserveStockUseCase(inbox, products, stockLevels, reservations, outbox, ids, clock);
    }

    @Bean
    ConfirmStockReservationUseCase confirmStockReservationUseCase(
            ProcessedEvents inbox,
            StockLevelRepository stockLevels,
            StockReservationRepository reservations,
            Clock clock) {
        return new ConfirmStockReservationUseCase(inbox, stockLevels, reservations, clock);
    }

    @Bean
    ReleaseStockReservationUseCase releaseStockReservationUseCase(
            ProcessedEvents inbox,
            StockLevelRepository stockLevels,
            StockReservationRepository reservations,
            InventoryEventOutbox outbox,
            Clock clock) {
        return new ReleaseStockReservationUseCase(inbox, stockLevels, reservations, outbox, clock);
    }

    @Bean
    ReconcileInventoryUseCase reconcileInventoryUseCase(
            InventoryDiagnostics diagnostics, Clock clock, InventoryProperties properties) {
        InventoryProperties.Reconciliation reconciliation = properties.reconciliation();
        return new ReconcileInventoryUseCase(
                diagnostics, clock, reconciliation.agedAfter(), reconciliation.sampleSize());
    }
}
