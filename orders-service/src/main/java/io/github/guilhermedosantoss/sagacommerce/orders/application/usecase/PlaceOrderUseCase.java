package io.github.guilhermedosantoss.sagacommerce.orders.application.usecase;

import io.github.guilhermedosantoss.sagacommerce.orders.application.port.out.IdempotencyKeyAlreadyClaimedException;
import java.time.Clock;
import java.util.Objects;

/**
 * Accepts an order exactly once per {@code Idempotency-Key} (blueprint §13).
 *
 * <ol>
 *   <li>Known key, same payload: replay of the original acceptance, no new effect.
 *   <li>Known key, different payload: {@link IdempotencyKeyReusedException} (409).
 *   <li>New key: creates order + key + outbox row atomically. If a concurrent request claimed the key
 *       first, this transaction rolls back and the request is answered as a replay of the winner.
 * </ol>
 *
 * <p>Not transactional itself: each step runs in its own transaction.
 */
public final class PlaceOrderUseCase {

    private final OrderPlacementTransactions transactions;
    private final Clock clock;

    public PlaceOrderUseCase(OrderPlacementTransactions transactions, Clock clock) {
        this.transactions = Objects.requireNonNull(transactions, "transactions");
        this.clock = Objects.requireNonNull(clock, "clock");
    }

    public PlaceOrderResult execute(PlaceOrderCommand command) {
        var replay = transactions.findReplay(command, clock.instant());
        if (replay.isPresent()) {
            return replay.get();
        }
        try {
            return transactions.create(command, clock.instant());
        } catch (IdempotencyKeyAlreadyClaimedException lostRace) {
            return transactions
                    .findReplay(command, clock.instant())
                    .orElseThrow(() -> new IllegalStateException(
                            "Idempotency-Key claimed concurrently but no live record found", lostRace));
        }
    }
}
