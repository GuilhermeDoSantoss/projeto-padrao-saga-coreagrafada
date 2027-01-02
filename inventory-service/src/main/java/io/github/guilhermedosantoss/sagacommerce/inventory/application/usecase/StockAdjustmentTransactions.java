package io.github.guilhermedosantoss.sagacommerce.inventory.application.usecase;

import io.github.guilhermedosantoss.sagacommerce.inventory.application.idempotency.AdjustmentRecord;
import io.github.guilhermedosantoss.sagacommerce.inventory.application.port.out.IdGenerator;
import io.github.guilhermedosantoss.sagacommerce.inventory.application.port.out.StockAdjustmentStore;
import io.github.guilhermedosantoss.sagacommerce.inventory.application.port.out.StockLevelRepository;
import io.github.guilhermedosantoss.sagacommerce.inventory.domain.stock.StockLevel;
import java.time.Clock;
import java.time.Instant;
import java.util.Objects;
import java.util.Optional;
import org.springframework.transaction.annotation.Transactional;

/**
 * The two local transactions of a stock adjustment, kept apart from {@link AdjustStockUseCase} so that a
 * key conflict rolls the whole adjustment back and the replay reads the winner in a fresh transaction.
 */
public class StockAdjustmentTransactions {

    private final StockAdjustmentStore adjustments;
    private final StockLevelRepository stockLevels;
    private final IdGenerator ids;
    private final Clock clock;

    public StockAdjustmentTransactions(
            StockAdjustmentStore adjustments, StockLevelRepository stockLevels, IdGenerator ids, Clock clock) {
        this.adjustments = Objects.requireNonNull(adjustments, "adjustments");
        this.stockLevels = Objects.requireNonNull(stockLevels, "stockLevels");
        this.ids = Objects.requireNonNull(ids, "ids");
        this.clock = Objects.requireNonNull(clock, "clock");
    }

    /** @throws IdempotencyKeyReusedException if the key was used with another payload */
    @Transactional(readOnly = true)
    public Optional<AdjustStockResult> findReplay(AdjustStockCommand command) {
        return recordedResult(command);
    }

    /**
     * Locks the balances, applies the delta and stores the adjustment in one transaction.
     *
     * <p>The key is read again once the lock is held: a concurrent request with the same key may have committed while
     * this one waited. Its effect is already in the balance, so without this check a removal that used the stock up
     * would be answered as "insufficient stock" to the very client that made it.
     *
     * @throws ProductNotFoundException if the product does not exist
     * @throws IdempotencyKeyReusedException if the key was used with another payload
     * @throws io.github.guilhermedosantoss.sagacommerce.inventory.domain.stock.InsufficientStockException if the removal exceeds the available balance
     */
    @Transactional
    public AdjustStockResult apply(AdjustStockCommand command) {
        StockLevel stock = stockLevels
                .lock(command.productId())
                .orElseThrow(() -> new ProductNotFoundException(command.productId()));
        Optional<AdjustStockResult> alreadyApplied = recordedResult(command);
        if (alreadyApplied.isPresent()) {
            return alreadyApplied.get();
        }
        Instant now = clock.instant();
        stock.adjust(command.delta(), now);
        stockLevels.update(stock);
        AdjustmentRecord record = new AdjustmentRecord(
                ids.next(),
                command.key(),
                command.fingerprint(),
                command.productId().value(),
                command.delta(),
                command.reason(),
                stock.available(),
                stock.reserved(),
                stock.sold(),
                now);
        adjustments.add(record);
        return AdjustStockResult.of(record, false);
    }

    private Optional<AdjustStockResult> recordedResult(AdjustStockCommand command) {
        return adjustments.findByKey(command.key()).map(record -> {
            if (!record.fingerprint().equals(command.fingerprint())) {
                throw new IdempotencyKeyReusedException(command.key());
            }
            return AdjustStockResult.of(record, true);
        });
    }
}
