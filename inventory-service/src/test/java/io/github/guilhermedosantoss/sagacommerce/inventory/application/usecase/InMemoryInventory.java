package io.github.guilhermedosantoss.sagacommerce.inventory.application.usecase;

import io.github.guilhermedosantoss.sagacommerce.inventory.application.idempotency.AdjustmentRecord;
import io.github.guilhermedosantoss.sagacommerce.inventory.application.idempotency.IdempotencyKey;
import io.github.guilhermedosantoss.sagacommerce.inventory.application.port.out.AdjustmentKeyAlreadyClaimedException;
import io.github.guilhermedosantoss.sagacommerce.inventory.application.port.out.DuplicateEventException;
import io.github.guilhermedosantoss.sagacommerce.inventory.application.port.out.InventoryEventOutbox;
import io.github.guilhermedosantoss.sagacommerce.inventory.application.port.out.ProcessedEvents;
import io.github.guilhermedosantoss.sagacommerce.inventory.application.port.out.ProductRepository;
import io.github.guilhermedosantoss.sagacommerce.inventory.application.port.out.ReservationAlreadyExistsException;
import io.github.guilhermedosantoss.sagacommerce.inventory.application.port.out.StockAdjustmentStore;
import io.github.guilhermedosantoss.sagacommerce.inventory.application.port.out.StockLevelRepository;
import io.github.guilhermedosantoss.sagacommerce.inventory.application.port.out.StockReservationRepository;
import io.github.guilhermedosantoss.sagacommerce.inventory.domain.product.Product;
import io.github.guilhermedosantoss.sagacommerce.inventory.domain.product.ProductId;
import io.github.guilhermedosantoss.sagacommerce.inventory.domain.reservation.OrderId;
import io.github.guilhermedosantoss.sagacommerce.inventory.domain.reservation.StockReservation;
import io.github.guilhermedosantoss.sagacommerce.inventory.domain.reservation.TransitionResult;
import io.github.guilhermedosantoss.sagacommerce.inventory.domain.stock.StockLevel;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

/**
 * In-memory adapters for use-case unit tests. They model the port contracts only; locking, transactions
 * and constraints are verified against PostgreSQL in the integration tests.
 */
final class InMemoryInventory
        implements ProcessedEvents,
                ProductRepository,
                StockLevelRepository,
                StockReservationRepository,
                InventoryEventOutbox,
                StockAdjustmentStore {

    record Recorded(String type, UUID reservationId, UUID causationId, String detail) {}

    final Map<String, TransitionResult> inbox = new HashMap<>();
    final Map<ProductId, Product> products = new HashMap<>();
    final Map<ProductId, StockLevel> stocks = new HashMap<>();
    final Map<OrderId, StockReservation> reservations = new HashMap<>();
    final Map<String, AdjustmentRecord> adjustments = new HashMap<>();
    final List<Recorded> events = new ArrayList<>();
    final List<String> locks = new ArrayList<>();

    @Override
    public void register(EventReceipt receipt, OrderId orderId) {
        String key = receipt.consumer() + "/" + receipt.eventId();
        if (inbox.putIfAbsent(key, TransitionResult.APPLIED) != null) {
            throw new DuplicateEventException(receipt.consumer(), receipt.eventId(), null);
        }
    }

    @Override
    public void recordOutcome(EventReceipt receipt, TransitionResult outcome) {
        inbox.put(receipt.consumer() + "/" + receipt.eventId(), outcome);
    }

    @Override
    public void add(Product product) {
        products.put(product.id(), product);
    }

    @Override
    public Optional<Product> findById(ProductId id) {
        return Optional.ofNullable(products.get(id));
    }

    @Override
    public void add(StockLevel stockLevel) {
        stocks.put(stockLevel.productId(), stockLevel);
    }

    @Override
    public Optional<StockLevel> lock(ProductId productId) {
        locks.add("stock:" + productId);
        StockLevel stored = stocks.get(productId);
        return Optional.ofNullable(stored)
                .map(s -> StockLevel.restore(s.productId(), s.available(), s.reserved(), s.sold(), s.updatedAt()));
    }

    @Override
    public void update(StockLevel stockLevel) {
        stocks.put(stockLevel.productId(), stockLevel);
    }

    @Override
    public void add(StockReservation reservation) {
        if (reservations.putIfAbsent(reservation.orderId(), reservation) != null) {
            throw new ReservationAlreadyExistsException(reservation.orderId(), null);
        }
    }

    @Override
    public Optional<StockReservation> findByOrderId(OrderId orderId) {
        return Optional.ofNullable(reservations.get(orderId)).map(InMemoryInventory::copy);
    }

    @Override
    public Optional<StockReservation> lockByOrderId(OrderId orderId) {
        locks.add("reservation:" + orderId);
        return findByOrderId(orderId);
    }

    @Override
    public void update(StockReservation reservation) {
        reservations.put(reservation.orderId(), reservation);
    }

    @Override
    public void stockReserved(StockReservation reservation, EventReceipt cause, String customerId, String paymentType) {
        events.add(new Recorded(
                "inventory.reserved", reservation.id().value(), cause.eventId(), customerId + "/" + paymentType));
    }

    @Override
    public void reservationRejected(StockReservation reservation, EventReceipt cause) {
        events.add(new Recorded(
                "inventory.insufficient-stock",
                reservation.id().value(),
                cause.eventId(),
                reservation.rejectionReason().name()));
    }

    @Override
    public void stockReleased(StockReservation reservation, EventReceipt cause, UUID paymentId) {
        events.add(new Recorded("inventory.released", reservation.id().value(), cause.eventId(), paymentId.toString()));
    }

    @Override
    public Optional<AdjustmentRecord> findByKey(IdempotencyKey key) {
        return Optional.ofNullable(adjustments.get(key.value()));
    }

    @Override
    public void add(AdjustmentRecord record) {
        if (adjustments.putIfAbsent(record.key().value(), record) != null) {
            throw new AdjustmentKeyAlreadyClaimedException(record.key(), null);
        }
    }

    StockLevel stock(ProductId id) {
        return stocks.get(id);
    }

    private static StockReservation copy(StockReservation r) {
        return StockReservation.restore(
                r.id(),
                r.orderId(),
                r.productId(),
                r.quantity(),
                r.unitPrice(),
                r.totalAmount(),
                r.status(),
                r.rejectionReason(),
                r.createdAt(),
                r.updatedAt(),
                r.confirmedAt(),
                r.releasedAt());
    }
}
