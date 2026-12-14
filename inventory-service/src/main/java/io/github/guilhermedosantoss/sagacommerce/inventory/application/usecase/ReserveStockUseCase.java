package io.github.guilhermedosantoss.sagacommerce.inventory.application.usecase;

import io.github.guilhermedosantoss.sagacommerce.inventory.application.port.out.IdGenerator;
import io.github.guilhermedosantoss.sagacommerce.inventory.application.port.out.InventoryEventOutbox;
import io.github.guilhermedosantoss.sagacommerce.inventory.application.port.out.ProcessedEvents;
import io.github.guilhermedosantoss.sagacommerce.inventory.application.port.out.ProductRepository;
import io.github.guilhermedosantoss.sagacommerce.inventory.application.port.out.StockLevelRepository;
import io.github.guilhermedosantoss.sagacommerce.inventory.application.port.out.StockReservationRepository;
import io.github.guilhermedosantoss.sagacommerce.inventory.domain.product.Product;
import io.github.guilhermedosantoss.sagacommerce.inventory.domain.reservation.ReservationDecision;
import io.github.guilhermedosantoss.sagacommerce.inventory.domain.reservation.ReservationId;
import io.github.guilhermedosantoss.sagacommerce.inventory.domain.reservation.ReservationPolicy;
import io.github.guilhermedosantoss.sagacommerce.inventory.domain.reservation.StockReservation;
import io.github.guilhermedosantoss.sagacommerce.inventory.domain.reservation.TransitionResult;
import io.github.guilhermedosantoss.sagacommerce.inventory.domain.stock.StockLevel;
import java.time.Clock;
import java.time.Instant;
import java.util.Objects;
import java.util.Optional;
import org.springframework.transaction.annotation.Transactional;

/**
 * {@code orders.created} → one durable decision per order (blueprint §12.2, ADR-006, ADR-007).
 *
 * <ol>
 *   <li>Inbox insert (first statement): a repeated event ends here as a duplicate.
 *   <li>Lock the product balances: concurrent reservations of the same product run one at a time.
 *   <li>Look for an existing decision <em>after</em> the lock, so a concurrent decision committed while
 *       waiting is seen; a plain earlier read would not be enough (finding I1 of the reference).
 *   <li>Decide with {@link ReservationPolicy}, move the balances, store the decision (RESERVED or REJECTED)
 *       and the outgoing event in the same transaction.
 * </ol>
 *
 * <p>{@code UNIQUE(order_id)} is the last barrier for an unknown product (no row to lock): a concurrent
 * second decision fails with {@code ReservationAlreadyExistsException} and its retry ends as {@code NO_OP}.
 */
public class ReserveStockUseCase {

    private final ProcessedEvents inbox;
    private final ProductRepository products;
    private final StockLevelRepository stockLevels;
    private final StockReservationRepository reservations;
    private final InventoryEventOutbox outbox;
    private final IdGenerator ids;
    private final Clock clock;
    private final ReservationPolicy policy = new ReservationPolicy();

    public ReserveStockUseCase(
            ProcessedEvents inbox,
            ProductRepository products,
            StockLevelRepository stockLevels,
            StockReservationRepository reservations,
            InventoryEventOutbox outbox,
            IdGenerator ids,
            Clock clock) {
        this.inbox = Objects.requireNonNull(inbox, "inbox");
        this.products = Objects.requireNonNull(products, "products");
        this.stockLevels = Objects.requireNonNull(stockLevels, "stockLevels");
        this.reservations = Objects.requireNonNull(reservations, "reservations");
        this.outbox = Objects.requireNonNull(outbox, "outbox");
        this.ids = Objects.requireNonNull(ids, "ids");
        this.clock = Objects.requireNonNull(clock, "clock");
    }

    /**
     * @throws io.github.guilhermedosantoss.sagacommerce.inventory.application.port.out.DuplicateEventException if the event was already processed
     */
    @Transactional
    public ReservationOutcome execute(ReserveStockCommand command) {
        inbox.register(command.receipt(), command.orderId());

        Optional<Product> product = products.findById(command.productId());
        Optional<StockLevel> stock = product.isPresent() ? stockLevels.lock(command.productId()) : Optional.empty();

        Optional<StockReservation> existing = reservations.findByOrderId(command.orderId());
        if (existing.isPresent()) {
            // a decision is never re-taken; a different product or quantity means a producer bug
            TransitionResult result = existing.get().matches(command.productId(), command.quantity())
                    ? TransitionResult.NO_OP
                    : TransitionResult.ANOMALY;
            inbox.recordOutcome(command.receipt(), result);
            return ReservationOutcome.of(result, existing.get());
        }

        Instant now = clock.instant();
        ReservationId id = new ReservationId(ids.next());
        StockReservation reservation;
        switch (policy.decide(product, stock, command.quantity())) {
            case ReservationDecision.Accept accept -> {
                StockLevel balances = stock.orElseThrow();
                balances.reserve(command.quantity(), now);
                stockLevels.update(balances);
                reservation =
                        StockReservation.reserve(id, command.orderId(), product.orElseThrow(), command.quantity(), now);
                reservations.add(reservation);
                outbox.stockReserved(reservation, command.receipt(), command.customerId(), command.paymentType());
            }
            case ReservationDecision.Reject reject -> {
                reservation = StockReservation.reject(
                        id, command.orderId(), command.productId(), command.quantity(), reject.reason(), now);
                reservations.add(reservation);
                outbox.reservationRejected(reservation, command.receipt());
            }
        }
        return ReservationOutcome.of(TransitionResult.APPLIED, reservation);
    }
}
