package io.github.guilhermedosantoss.sagacommerce.inventory.application.usecase;

import io.github.guilhermedosantoss.sagacommerce.inventory.application.port.out.AdjustmentKeyAlreadyClaimedException;
import java.util.Objects;

/**
 * Applies a stock adjustment exactly once per {@code Idempotency-Key} (blueprint §13): a known key with the
 * same payload replays the original result, with another payload it is a 409, and a key claimed by a
 * concurrent request is answered as a replay of the winner. Not transactional itself.
 */
public final class AdjustStockUseCase {

    private final StockAdjustmentTransactions transactions;

    public AdjustStockUseCase(StockAdjustmentTransactions transactions) {
        this.transactions = Objects.requireNonNull(transactions, "transactions");
    }

    public AdjustStockResult execute(AdjustStockCommand command) {
        var replay = transactions.findReplay(command);
        if (replay.isPresent()) {
            return replay.get();
        }
        try {
            return transactions.apply(command);
        } catch (AdjustmentKeyAlreadyClaimedException lostRace) {
            return transactions
                    .findReplay(command)
                    .orElseThrow(() -> new IllegalStateException(
                            "Idempotency-Key claimed concurrently but no adjustment found", lostRace));
        }
    }
}
